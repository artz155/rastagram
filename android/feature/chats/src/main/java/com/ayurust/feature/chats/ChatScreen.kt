package com.ayurust.feature.chats

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlin.math.abs
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.Message
import com.ayurust.feature.chats.media.MediaViewer
import com.ayurust.feature.chats.media.buildViewerEntries
import com.ayurust.feature.chats.media.AlbumBubble
import com.ayurust.feature.chats.media.MessageBubble
import com.ayurust.feature.chats.media.TelegramText
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.components.ConversationWallpaper
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatDaySeparator
import com.ayurust.ui.components.formatMessageTime
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    title: String,
    state: ChatUiState,
    onBack: () -> Unit,
    onLoadOlder: () -> Unit,
    onRetry: () -> Unit,
    onSend: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onReply: (Message) -> Unit,
    onDelete: (Message) -> Unit,
    onDownload: (Message) -> Unit,
    onDownloadHandled: () -> Unit,
    onCancelDownload: (Message) -> Unit = {},
    onCancelReply: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    onRecordVideoNote: () -> Unit = {},
    onSendPhoto: (Uri) -> Unit = {},
    onSendAlbum: (List<Uri>, String) -> Unit = { _, _ -> },
    onStartVoice: () -> Unit = {},
    onCancelVoice: () -> Unit = {},
    onSendVoice: () -> Unit = {},
    forwardTargets: List<Chat> = emptyList(),
    onEdit: (Message) -> Unit = {},
    onSaveEdit: (String) -> Unit = {},
    onCancelEdit: () -> Unit = {},
    onForward: (Message, Long) -> Unit = { _, _ -> },
    onForwardAnonymous: (Message, Long) -> Unit = { _, _ -> },
    onReaction: (Message, String) -> Unit = { _, _ -> },
    showMessageReactions: Boolean = true,
    /** Ordered emoji of the quick picker; see [ReactionPalette]. */
    quickReactions: List<String> = ReactionPalette.DEFAULT,
    onQuickReactionsChange: (List<String>) -> Unit = {},

    lessRoundedTextBubbles: Boolean = false,
    reducedStickers: Boolean = false,
    hideKeyboardOnScroll: Boolean = false,
    markdownCompose: Boolean = false,
    onEmojiUsed: (String) -> Unit = {},
    swipeToReplyEnabled: Boolean = true,
    doubleTapToReplyEnabled: Boolean = false,
    /** Explicit gesture choices; null keeps the legacy switch behaviour. */
    doubleTapAction: GestureAction? = null,
    swipeRightAction: GestureAction? = null,
    swipeLeftAction: GestureAction = GestureAction.NONE,
    onShowReactions: (Message) -> Unit = {},
    onCloseReactions: () -> Unit = {},
    /**
     * Host hook for jumping outside the loaded window. The in-screen
     * "go to date" action resolves against [ChatUiState.messages] itself, so it
     * does not call this; the parameter stays for source compatibility with the
     * caller.
     */
    onJumpToDate: (Long) -> Unit = {},
    onToggleVoice: (Message) -> Unit = {},
    onCloseVideo: () -> Unit = {},
    onRepeat: (Message) -> Unit = {},
    onSaveToGallery: (Message) -> Unit = {},
    onDeleteLocally: (Message) -> Unit = {},
    onShowEdits: (Message) -> Unit = {},
    onCloseEdits: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onStartSelection: (Message) -> Unit = {},
    onToggleSelected: (Message) -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    onForwardSelected: (List<Long>) -> Unit = {},
    onForwardSelectedAnonymously: (Set<Long>, Long) -> Unit = { _, _ -> },
    onSelectAll: () -> Unit = {},
    selectedText: () -> String = { "" },
    onRevealFiltered: (Message) -> Unit = {},
    pinned: Message? = null,
    muted: Boolean = false,
    onToggleMuted: () -> Unit = {},
    onToggleSilentSend: () -> Unit = {},
    onSchedule: (String, Long) -> Unit = { _, _ -> },
    onScheduleWhenOnline: (String) -> Unit = {},
    onOpenScheduled: () -> Unit = {},
    onCloseScheduled: () -> Unit = {},
    onCancelScheduled: (List<Long>) -> Unit = {},
    onTranslate: (Message) -> Unit = {},
    onTranscribe: (Message) -> Unit = {},
    onVoiceSpeed: (Message) -> Unit = {},
    onVoiceSeek: (Message, Long) -> Unit = { _, _ -> },
    showSenders: Boolean = false,
    onToggleStickers: () -> Unit = {},
    onSendSticker: (com.ayurust.data.model.Sticker) -> Unit = {},
    onSelectStickerSet: (com.ayurust.data.model.StickerSet) -> Unit = {},
    onRemoveStickerRecent: (Long) -> Unit = {},
    onLoadStickerSets: () -> Unit = {},
    onUninstallStickerSet: (com.ayurust.data.model.StickerSet) -> Unit = {},
    onMoveStickerSet: (Int, Int) -> Unit = { _, _ -> },
    onStickerPreview: (suspend (com.ayurust.data.model.StickerSet) -> Result<com.ayurust.data.model.StickerPreview>)? = null,
    onStickerPreviewByLink: (suspend (String) -> Result<com.ayurust.data.model.StickerPreview>)? = null,
    onStickerInstall: (suspend (com.ayurust.data.model.StickerSet) -> Result<Boolean>)? = null,
    onOpenSearch: () -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onSearchQuery: (String) -> Unit = {},
    onSearchFilter: (String) -> Unit = {},
    onJumpToMessage: (Message) -> Unit = {},
    onPinMessage: (Message, Boolean) -> Unit = { _, _ -> },
    onReadUntil: (Message) -> Unit = {},
    onClearHistoryUntil: (Message) -> Unit = {},
    onOpenInfo: () -> Unit = {},
    onVideoPicked: (android.net.Uri) -> Unit = {},
    onFilePicked: (android.net.Uri) -> Unit = {},
    onVotePoll: (Message, Int) -> Unit = { _, _ -> },
    onInlineButton: (Message, InlineButton) -> Unit = { _, _ -> },
    onSendPoll: (String, List<String>, Boolean, Int?) -> Unit = { _, _, _, _ -> },
    onSendLocation: (Double, Double) -> Unit = { _, _ -> },
    /** Loads the local contact list for the "Share contact" picker. */
    onLoadContacts: suspend () -> List<com.ayurust.data.model.Contact> = { emptyList() },
    /** Shares one contact card in this chat. */
    onSendContact: (com.ayurust.data.model.Contact) -> Unit = {},
    /** Adds the author of a received contact card to the address book. */
    onAddContact: (com.ayurust.data.model.ContactCard) -> Unit = {},
    onDismissCallbackAlert: () -> Unit = {},
    onExternalUrlHandled: () -> Unit = {},
    active: Boolean = true,
    wallpaper: com.ayurust.ui.components.WallpaperStyle =
        com.ayurust.ui.components.WallpaperStyle.PATTERN,
    /** Embedded wallpaper of an imported Telegram theme, when it has one. */
    wallpaperImagePath: String? = null,
    /** Background blur in dp, 0..25; zero keeps the wallpaper unchanged. */
    wallpaperBlur: Int = 0,
    /** Black scrim over the background in percent, 0..80; zero disables it. */
    wallpaperDim: Int = 0,
    /** Chat kind for message links; `null` infers it from the dialog id. */
    chatKind: ChatKind? = null,
    /** Public @username of the chat, when the host already knows it. */
    chatUsername: String? = null,
) {
    val strings = LocalUiStrings.current
    // An explicit setting wins; otherwise the legacy switch keeps its old meaning.
    val effectiveDoubleTapAction = doubleTapAction
        ?: if (doubleTapToReplyEnabled) GestureAction.REPLY else GestureAction.NONE
    val effectiveSwipeRightAction = swipeRightAction
        ?: if (swipeToReplyEnabled) GestureAction.REPLY else GestureAction.NONE
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // "Go to date" state. The picked message is stored as an id and resolved to
    // a row index inside an effect, so a window refresh cannot leave a stale
    // index behind. [jumpHighlightId] is separate from the host search-jump
    // highlight that arrives through `state.highlightedId`.
    var dateJumpTargetId by remember { mutableStateOf<Long?>(null) }
    var jumpHighlightId by remember { mutableStateOf<Long?>(null) }
    val showJumpButton by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 3 }
    }
    val rows = remember(state.messages, state.filterRegexes, state.revealedFiltered) {
        buildChatRows(state.messages) { state.isFiltered(it) }
    }
    // Reply previews resolve the quoted message by id. A linear scan per visible
    // bubble made a full window O(n²); one map per message list keeps it O(1).
    val messagesById = remember(state.messages) { state.messages.associateBy { it.id } }
    LaunchedEffect(state.jumpRequest) {
        val id = state.highlightedId ?: return@LaunchedEffect
        val index = rows.indexOfFirst { row -> row.messages.any { it.id == id } }
        if (index >= 0) {
            listState.animateScrollToItem(index)
        }
    }
    // Scrolls to the message chosen in the date picker; re-resolves its index
    // if the loaded window changed before or during the scroll.
    LaunchedEffect(dateJumpTargetId, rows) {
        val id = dateJumpTargetId ?: return@LaunchedEffect
        val index = rows.indexOfFirst { row -> row.messages.any { it.id == id } }
        if (index < 0) {
            dateJumpTargetId = null
            return@LaunchedEffect
        }
        listState.animateScrollToItem(index)
        jumpHighlightId = id
        dateJumpTargetId = null
    }
    LaunchedEffect(jumpHighlightId) {
        val id = jumpHighlightId ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MILLIS)
        if (jumpHighlightId == id) jumpHighlightId = null
    }
    val motionEnabled = LocalAyuMotionEnabled.current
    // Follow the message that was just sent: the optimistic row is inserted at
    // index 0 of the reversed list, so staying in older history would hide it.
    LaunchedEffect(state.sending) {
        // Editing also flips `sending`; it must not pull the reader away from
        // the message they are editing.
        if (state.sending && state.editing == null) {
            listState.animateScrollToItem(0)
        }
    }
    val scrolled by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0
        }
    }
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeVisibleState = rememberUpdatedState(WindowInsets.isImeVisible)
    val hideKeyboardOnScrollState = rememberUpdatedState(hideKeyboardOnScroll)
    LaunchedEffect(listState) {
        var previousIndex = listState.firstVisibleItemIndex
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.isScrollInProgress
        }.collect { (index, scrolling) ->
            if (shouldHideKeyboardOnScroll(
                    enabled = hideKeyboardOnScrollState.value,
                    imeVisible = imeVisibleState.value,
                    scrolling = scrolling,
                    previousFirstVisibleIndex = previousIndex,
                    currentFirstVisibleIndex = index,
                )
            ) {
                keyboardController?.hide()
            }
            previousIndex = index
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    var actionTarget by remember { mutableStateOf<Message?>(null) }
    var stickerSetsOpen by rememberSaveable { mutableStateOf(false) }
    var clearUntilTarget by remember { mutableStateOf<Message?>(null) }
    var reactionTarget by remember { mutableStateOf<Message?>(null) }
    var quickReactionsEditorOpen by remember { mutableStateOf(false) }
    var datePickerOpen by remember { mutableStateOf(false) }
    var forwardTarget by remember { mutableStateOf<Message?>(null) }
    var forwardSelection by remember { mutableStateOf(false) }
    var forwardSelectionAnonymous by remember { mutableStateOf(false) }
    var forwardChoices by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var detailsTarget by remember { mutableStateOf<Message?>(null) }
    var textSelectTarget by remember { mutableStateOf<Message?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    /**
     * Starts a "go to date" jump for the first message sent on [epochDay]
     * (local zone). A day outside the loaded window is reported with a toast
     * instead of triggering a fetch.
     */
    fun jumpToDateInWindow(epochDay: Long) {
        val index = JumpToDate.findTarget(state.messages, epochDay, zone)
        val target = state.messages.getOrNull(index)
        if (target == null) {
            android.widget.Toast.makeText(
                context,
                strings.jumpNoMessages,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            return
        }
        dateJumpTargetId = target.id
    }

    LaunchedEffect(state.notice) {
        state.notice?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Bot callback alerts are modal: they are not also mirrored into a toast.
    state.callbackAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = onDismissCallbackAlert,
            text = { Text(alert) },
            confirmButton = {
                TextButton(onClick = onDismissCallbackAlert) { Text(strings.ok) }
            },
        )
    }

    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    fun openAllowed(url: String) {
        if (ExternalLinks.isAllowedExternalScheme(url)) {
            runCatching { uriHandler.openUri(url) }
        }
    }
    fun handleInlineButton(message: Message, button: InlineButton) {
        when (val kind = button.kind) {
            is com.ayurust.data.model.InlineButtonKind.Callback -> onInlineButton(message, button)
            is com.ayurust.data.model.InlineButtonKind.Url -> openAllowed(kind.url)
            is com.ayurust.data.model.InlineButtonKind.WebView -> openAllowed(kind.url)
            is com.ayurust.data.model.InlineButtonKind.Copy ->
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(kind.text))
            is com.ayurust.data.model.InlineButtonKind.SwitchInline ->
                onDraftChange(kind.query)
            com.ayurust.data.model.InlineButtonKind.Other -> Unit
        }
    }

    // A link returned by a callback goes through the same scheme allowlist as
    // inline URL buttons instead of a bare Intent.
    LaunchedEffect(state.externalUrl) {
        val url = state.externalUrl ?: return@LaunchedEffect
        openAllowed(url)
        onExternalUrlHandled()
    }

    LaunchedEffect(state.downloaded) {
        val downloaded = state.downloaded ?: return@LaunchedEffect
        runCatching {
            val file = File(downloaded.path)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(uri, downloaded.mimeType)
                .addFlags(
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK,
                )
            context.startActivity(intent)
        }.onFailure {
            android.widget.Toast.makeText(
                context,
                "No app can open ${downloaded.mimeType}",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        onDownloadHandled()
    }

    LaunchedEffect(lifecycleOwner, active) {
        if (!active) return@LaunchedEffect
        // Live message/read events are the primary update path. The local page
        // is reloaded as a safety net only, and immediately after a resume so a
        // background gap never delays the first visible message.
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastRefreshAt = 0L
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (ChatRefreshPolicy.isDue(now - lastRefreshAt)) {
                    lastRefreshAt = now
                    onRefresh()
                }
                delay(ChatRefreshPolicy.TICK_MS)
            }
        }
    }

    LaunchedEffect(listState, rows.size, state.remoteExhausted, active) {
        if (!active || state.remoteExhausted || rows.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (lastVisible >= rows.size - 8) onLoadOlder()
            }
    }

    BackHandler(enabled = active && (state.viewer != null || state.videoPlayback != null)) {
        onDownloadHandled()
        onCloseVideo()
    }
    BackHandler(enabled = active && state.selectedIds.isNotEmpty()) {
        onClearSelection()
    }
    BackHandler(enabled = active && stickerSetsOpen) {
        stickerSetsOpen = false
    }
    LaunchedEffect(stickerSetsOpen) {
        if (stickerSetsOpen) onLoadStickerSets()
    }

    Box(modifier.fillMaxSize().imePadding()) {
        Scaffold(
            topBar = {
                val colors = MaterialTheme.colorScheme
                val selecting = state.selectedIds.isNotEmpty()
                Column {
                    TopAppBar(
                        expandedHeight = 54.dp,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = if (selecting) colors.primaryContainer else colors.surface,
                            navigationIconContentColor = if (selecting) colors.onPrimaryContainer else colors.onSurface,
                            titleContentColor = if (selecting) colors.onPrimaryContainer else colors.onSurface,
                            actionIconContentColor = if (selecting) colors.onPrimaryContainer else colors.onSurface,
                        ),
                        title = {
                            Column(
                                modifier = Modifier.clickable(
                                    enabled = !selecting,
                                    onClick = onOpenInfo,
                                ),
                            ) {
                                Text(
                                    if (selecting) String.format(strings.selectedCount, state.selectedIds.size) else title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!selecting) {
                                    val typingLabel = state.typing?.let { kind ->
                                        when (kind) {
                                            com.ayurust.data.model.TypingKind.TYPING -> "typing…"
                                            com.ayurust.data.model.TypingKind.RECORDING -> "recording audio…"
                                            com.ayurust.data.model.TypingKind.UPLOADING -> "sending a file…"
                                            com.ayurust.data.model.TypingKind.CHOOSING -> "choosing a sticker…"
                                        }
                                    }
                                    Text(
                                        typingLabel ?: String.format(strings.localHistory, state.messages.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (typingLabel != null) colors.primary else colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = if (selecting) onClearSelection else onBack) {
                                if (selecting) {
                                    Icon(Icons.Filled.Close, contentDescription = "Cancel selection")
                                } else {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        },
                        actions = {
                            if (selecting) {
                                IconButton(onClick = onSelectAll) {
                                    Icon(Icons.Filled.SelectAll, contentDescription = strings.selectAll)
                                }
                                IconButton(onClick = { forwardChoices = emptySet(); forwardSelectionAnonymous = false; forwardSelection = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "Forward")
                                }
                                IconButton(
                                    enabled = !state.anonymousForwarding,
                                    onClick = {
                                        forwardChoices = emptySet()
                                        forwardSelectionAnonymous = true
                                        forwardSelection = true
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.Person,
                                        contentDescription = strings.forwardWithoutAuthor,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val text = selectedText()
                                        if (text.isNotBlank()) {
                                            clipboard.setText(AnnotatedString(text))
                                            onClearSelection()
                                        }
                                    },
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy")
                                }
                                IconButton(onClick = onDeleteSelected) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                            } else {
                                IconButton(onClick = onOpenSearch) {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = "Search in chat",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                var menuOpen by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            contentDescription = "More",
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(if (muted) "Unmute" else "Mute") },
                                            onClick = {
                                                menuOpen = false
                                                onToggleMuted()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.scheduledMessages) },
                                            onClick = {
                                                menuOpen = false
                                                onOpenScheduled()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.jumpToDate) },
                                            onClick = {
                                                menuOpen = false
                                                datePickerOpen = true
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.exportChat) },
                                            onClick = {
                                                menuOpen = false
                                                val exported = state.messages.filter {
                                                    it.id > 0 && !state.isFiltered(it)
                                                }
                                                if (exported.isEmpty()) {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        strings.exportChatEmpty,
                                                        android.widget.Toast.LENGTH_SHORT,
                                                    ).show()
                                                } else {
                                                    scope.launch {
                                                        val file = withContext(Dispatchers.IO) {
                                                            runCatching {
                                                                writeChatExport(context, title, exported)
                                                            }.getOrNull()
                                                        }
                                                        if (file == null) {
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                strings.exportChatFailed,
                                                                android.widget.Toast.LENGTH_SHORT,
                                                            ).show()
                                                        } else {
                                                            runCatching {
                                                                shareChatExport(
                                                                    context,
                                                                    file,
                                                                    strings.exportChatTitle,
                                                                )
                                                            }.onFailure {
                                                                android.widget.Toast.makeText(
                                                                    context,
                                                                    strings.exportChatFailed,
                                                                    android.widget.Toast.LENGTH_SHORT,
                                                                ).show()
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Call") },
                                            enabled = false,
                                            onClick = { menuOpen = false },
                                        )
                                    }
                                }
                            }
                        },
                    )
                    HorizontalDivider(
                        // A thin accent line marks the header once the history is
                        // scrolled; the tint follows the Ayu accent (red by default).
                        color = colors.primary.copy(alpha = if (scrolled) 0.35f else 0f),
                    )
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                val error = state.error
                if (error != null && state.messages.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Could not load older messages: $error",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRetry) {
                                Text(strings.retry)
                            }
                        }
                    }
                }
                pinned?.let { pinnedMessage ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = strings.pinned,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.padding(horizontal = 4.dp))
                            Text(
                                text = pinnedMessage.text.ifBlank { strings.mediaMessage },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (state.searchOpen) {
                    androidx.compose.material3.OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchQuery,
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Filled.Search, contentDescription = null)
                        },
                        trailingIcon = {
                            IconButton(onClick = onCloseSearch) {
                                Icon(Icons.Filled.Close, contentDescription = "Close search")
                            }
                        },
                        placeholder = { Text("Search in chat") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "text" to strings.all,
                            "photo" to strings.photos,
                            "video" to strings.videos,
                            "file" to strings.files,
                            "link" to strings.links,
                            "voice" to strings.voice,
                            "music" to strings.music,
                        ).forEach { (filter, label) ->
                            FilterChip(
                                selected = state.searchFilter == filter,
                                onClick = { onSearchFilter(filter) },
                                label = { Text(label) },
                            )
                        }
                    }
                    if (state.searchLoading) {
                        androidx.compose.material3.LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    state.searchError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )
                    }
                    if (state.searchResults.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            items(state.searchResults, key = { "search-${it.id}" }) { hit ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onJumpToMessage(hit) }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = hit.text.ifBlank { strings.mediaMessage },
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatMessageTime(hit.sentAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    thickness = 0.5.dp,
                                )
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ConversationWallpaper(
                        modifier = Modifier.matchParentSize(),
                        style = wallpaper,
                        imagePath = wallpaperImagePath,
                        blurDp = wallpaperBlur.toFloat(),
                        dimPercent = wallpaperDim,
                    )
                    when {
                        state.loading && state.messages.isEmpty() -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }

                        state.messages.isEmpty() -> EmptyMessages(state.error, onRetry)

                        else -> LazyColumn(
                            state = listState,
                            reverseLayout = true,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 10.dp,
                                end = 10.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                            ),
                        ) {
                            itemsIndexed(
                                items = rows,
                                key = { _, row -> row.key },
                                contentType = { _, row ->
                                    when {
                                        row is AlbumMessageRow -> "album"
                                        row.newest.outgoing -> "out"
                                        else -> "in"
                                    }
                                },
                            ) { index, row ->
                                val older = rows.getOrNull(index + 1)?.newest
                                val newer = rows.getOrNull(index - 1)?.oldest
                                val day = dayKey(row.oldest.sentAt, zone)
                                val showSeparator = older == null || dayKey(older.sentAt, zone) != day
                                // A separator also breaks bubble grouping, so the
                                // "previous" neighbour only exists inside a day.
                                val previous = if (showSeparator) null else older
                                val itemMotion = if (motionEnabled) {
                                    Modifier.animateItem(
                                        fadeInSpec = AyuMotion.itemFadeIn,
                                        placementSpec = AyuMotion.itemPlacement,
                                        fadeOutSpec = AyuMotion.itemFadeOut,
                                    )
                                } else {
                                    Modifier
                                }
                                val openMedia: (Message) -> Unit = { message ->
                                    if (state.selectedIds.isNotEmpty()) {
                                        onToggleSelected(message)
                                    } else {
                                        when (message.media?.kind) {
                                            MediaKind.STICKER, null -> Unit
                                            else -> onDownload(message)
                                        }
                                    }
                                }
                                val longPress: (Message) -> Unit = { message ->
                                    if (state.selectedIds.isNotEmpty()) {
                                        onToggleSelected(message)
                                    } else {
                                        actionTarget = message
                                    }
                                }
                                Column(Modifier.fillMaxWidth().then(itemMotion)) {
                                    AnimatedVisibility(
                                        visible = showSeparator,
                                        enter = if (motionEnabled) {
                                            fadeIn(AyuMotion.tween(AyuMotion.Standard))
                                        } else {
                                            EnterTransition.None
                                        },
                                        exit = ExitTransition.None,
                                        label = "Day separator",
                                    ) {
                                        DaySeparator(formatDaySeparator(row.oldest.sentAt))
                                    }
                                    when (row) {
                                        is SingleMessageRow -> {
                                            val message = row.message
                                            if (state.isFiltered(message)) {
                                                FilteredMessageRow(
                                                    message = message,
                                                    onReveal = { onRevealFiltered(message) },
                                                )
                                            } else {
                                                val gesturesAllowed = state.selectedIds.isEmpty() &&
                                                    state.editing == null
                                                val doubleTapHandler: (() -> Unit)? = if (
                                                    active &&
                                                    gesturesAllowed &&
                                                    canDoubleTapReply(message)
                                                ) {
                                                    when (effectiveDoubleTapAction) {
                                                        GestureAction.REPLY -> ({ onReply(message) })
                                                        GestureAction.REACTION -> ({
                                                            reactionTarget = message
                                                        })
                                                        else -> null
                                                    }
                                                } else {
                                                    null
                                                }
                                                SwipeMessageGesture(
                                                    key = message.id,
                                                    rightAction = effectiveSwipeRightAction
                                                        .takeIf {
                                                            gesturesAllowed && (
                                                                it == GestureAction.REPLY ||
                                                                    (it == GestureAction.PIN &&
                                                                        message.id > 0L)
                                                                )
                                                        }
                                                        ?: GestureAction.NONE,
                                                    leftAction = swipeLeftAction
                                                        .takeIf {
                                                            gesturesAllowed && (
                                                                it == GestureAction.REPLY ||
                                                                    (it == GestureAction.PIN &&
                                                                        message.id > 0L)
                                                                )
                                                        }
                                                        ?: GestureAction.NONE,
                                                    onAction = { action ->
                                                        when (action) {
                                                            GestureAction.REPLY -> onReply(message)
                                                            GestureAction.PIN ->
                                                                onPinMessage(
                                                                    message,
                                                                    state.pinned?.id != message.id,
                                                                )
                                                            else -> Unit
                                                        }
                                                    },
                                                ) {
                                                    MessageBubble(
                                                        message = message,
                                                        repliedTo = message.replyTo?.let { id ->
                                                            messagesById[id]
                                                        },
                                                        thumbnailPath = state.thumbnails[message.id]
                                ?: message.media
                                    ?.takeIf { it.kind == MediaKind.STICKER }
                                    ?.id
                                    ?.toLongOrNull()
                                    ?.let { state.stickerThumbs[it] },
                                                        onTap = { openMedia(message) },
                                                        onLongPress = { longPress(message) },
                                                        onDoubleClick = doubleTapHandler,
                                                        selected = message.id in state.selectedIds,
                                                        onReaction = onReaction,
                                                        onVote = onVotePoll,
                                                        onInlineButton = { button -> handleInlineButton(message, button) },
                                                        showMessageReactions = showMessageReactions,
                                                        lessRoundedTextBubbles = lessRoundedTextBubbles,
                                                        reducedStickers = reducedStickers,
                                                        voicePlayback = state.voicePlayback,
                    downloading = message.id in state.downloadingIds,
                                                        onVoiceToggle = onToggleVoice,
                                                        onVoiceSpeed = onVoiceSpeed,
                                                        onVoiceSeek = onVoiceSeek,
                                                        joinsPrevious = previous != null &&
                                                            !state.isFiltered(previous) &&
                                                            message.canGroupWith(previous),
                                                        joinsNext = newer != null &&
                                                            dayKey(newer.sentAt, zone) == day &&
                                                            !state.isFiltered(newer) &&
                                                            message.canGroupWith(newer),
                                                        translatedText = state.translations[message.id],
                                                        translationOrigin =
                                                            state.translationOrigins[message.id],
                                                        transcription = state.transcriptions[message.id],
                                                        senderName = if (showSenders && !message.outgoing) {
                                                            incomingAuthorLabel(
                                                                state.senderNames,
                                                                message,
                                                                strings.unknownSender,
                                                                strings.anonymousAdmin,
                                                            )
                                                        } else {
                                                            null
                                                        },
                                                        highlighted = state.highlightedId == message.id ||
                                                            jumpHighlightId == message.id,
                                                        pendingInlineKeys = state.pendingInlineKeys,
                                                        customEmojiPaths = state.customEmojiPaths,
                                                        onAddContact = onAddContact,
                                                    )
                                                }
                                            }
                                        }
                                        is AlbumMessageRow -> AlbumBubble(
                                            messages = row.photos,
                                            repliedTo = row.photos.firstNotNullOfOrNull { photo ->
                                                photo.replyTo
                                            }?.let { id -> messagesById[id] },
                                            thumbnails = state.thumbnails,
                                            onTap = openMedia,
                                            onLongPress = longPress,
                                            onReaction = onReaction,
                                            selected = row.messages.any { it.id in state.selectedIds },
                                            showMessageReactions = showMessageReactions,
                                            joinsPrevious = previous != null &&
                                                !state.isFiltered(previous) &&
                                                row.oldest.canGroupWith(previous),
                                            joinsNext = newer != null &&
                                                dayKey(newer.sentAt, zone) == day &&
                                                !state.isFiltered(newer) &&
                                                row.newest.canGroupWith(newer),
                                            translatedText = row.photos.firstNotNullOfOrNull { photo ->
                                                state.translations[photo.id]
                                            },
                                            translationOrigin = row.photos.firstNotNullOfOrNull { photo ->
                                                if (state.translations.containsKey(photo.id)) {
                                                    state.translationOrigins[photo.id]
                                                } else {
                                                    null
                                                }
                                            },
                                            customEmojiPaths = state.customEmojiPaths,
                                            highlighted = row.messages.any {
                                                it.id == state.highlightedId ||
                                                    it.id == jumpHighlightId
                                            },
                                            senderName = if (showSenders) {
                                                row.photos.firstOrNull { !it.outgoing }?.let { photo ->
                                                    incomingAuthorLabel(
                                                        state.senderNames,
                                                        photo,
                                                        strings.unknownSender,
                                                        strings.anonymousAdmin,
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                        )
                                    }
                                }
                            }
                            if (state.loadingOlder) {
                                item(key = "older-loader", contentType = "loader") {
                                    Box(
                                        Modifier.fillMaxWidth().padding(8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            Modifier.height(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                }
                            }
                            if (state.windowLimitReached) {
                                item(key = "window-limit", contentType = "limit") {
                                    Text(
                                        "Older history is not loaded in this session (window limit).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.stickerPanelOpen) {
                    StickerPanel(
                        stickers = state.stickers,
                        thumbs = state.stickerThumbs,
                        loading = state.stickersLoading,
                        error = state.stickerError,
                        onSend = onSendSticker,
                        onManageSets = { stickerSetsOpen = true },
                        recents = state.recentStickers,
                        onRemoveRecent = onRemoveStickerRecent,
                        recentEmojis = state.recentEmojis,
                        onEmojiPick = { emoji ->
                            onDraftChange(state.draft + emoji)
                            onEmojiUsed(emoji)
                        },
                        sets = state.stickerSets.sets,
                        activeSetId = state.activeStickerSetId,
                        onSelectSet = onSelectStickerSet,
                    )
                }
                if (state.canPost) {
                    Composer(
                        sending = state.sending,
                        error = state.sendError,
                        draft = state.draft,
                        markdownCompose = markdownCompose,
                        replyingTo = state.replyingTo,
                        editing = state.editing,
                        botCommands = state.botCommands,
                        replyKeyboard = remember(state.messages) {
                            // Highest id carrying a keyboard, without sorting the
                            // whole in-memory window on every new message.
                            state.messages
                                .maxByOrNull { message ->
                                    if (message.replyKeyboard != null) message.id else Long.MIN_VALUE
                                }
                                ?.replyKeyboard
                        },
                        silentSend = state.silentSend,
                        onToggleSilentSend = onToggleSilentSend,
                        recentEmojis = state.recentEmojis,
                        onEmojiUsed = onEmojiUsed,
                        onDraftChange = onDraftChange,
                        onCancelReply = onCancelReply,
                        onCancelEdit = onCancelEdit,
                        onSend = { text ->
                            if (state.editing != null) onSaveEdit(text) else onSend(text)
                        },
                        onPhotoPicked = onSendPhoto,
                        onAlbumPicked = { picked -> onSendAlbum(picked, state.draft) },
                        onVideoPicked = onVideoPicked,
                        onFilePicked = onFilePicked,
                        onRecordVideoNote = onRecordVideoNote,
                        onToggleStickers = onToggleStickers,
                        voice = state.voice,
                        onStartVoice = onStartVoice,
                        onCancelVoice = onCancelVoice,
                        onSendVoice = onSendVoice,
                        onSchedule = onSchedule,
                        onScheduleWhenOnline = onScheduleWhenOnline,
                        onSendPoll = onSendPoll,
                        onSendLocation = onSendLocation,
                        onLoadContacts = onLoadContacts,
                        onSendContact = onSendContact,
                    )
                } else {
                    ReadOnlyComposerBar(strings.channelReadOnly)
                }
            }
        }

        if (active && stickerSetsOpen) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    // Swallow taps meant for the chat underneath; the manager
                    // itself keeps its own scrolling and buttons.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
                color = MaterialTheme.colorScheme.background,
            ) {
                StickerSetsScreen(
                    state = state.stickerSets,
                    onBack = { stickerSetsOpen = false },
                    onRetry = onLoadStickerSets,
                    onUninstall = onUninstallStickerSet,
                    onMove = onMoveStickerSet,
                    previewLoader = onStickerPreview,
                    linkPreviewLoader = onStickerPreviewByLink,
                    installAction = onStickerInstall,
                )
            }
        }

        if (showJumpButton && !stickerSetsOpen) {
            androidx.compose.material3.SmallFloatingActionButton(
                onClick = {
                    scope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 96.dp),
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Newest messages")
            }
        }

        // Photos and videos share one viewer so a swipe can cross both kinds.
        // The pager only covers media already cached in the loaded window.
        val viewerAnchorId = state.viewer?.messageId ?: state.videoPlayback?.messageId
        val viewerEntries = remember(
            state.messages,
            state.mediaFiles,
            state.thumbnails,
            state.viewer,
            state.videoPlayback,
        ) {
            buildViewerEntries(
                messages = state.messages,
                mediaFiles = state.mediaFiles,
                thumbnails = state.thumbnails,
                viewer = state.viewer,
                video = state.videoPlayback,
            )
        }
        if (active && viewerAnchorId != null && viewerEntries.isNotEmpty()) {
            MediaViewer(
                entries = viewerEntries,
                initialMessageId = viewerAnchorId,
                onClose = {
                    onDownloadHandled()
                    onCloseVideo()
                },
                onSave = { id ->
                    state.messages.firstOrNull { it.id == id }?.let(onSaveToGallery)
                },
                onForward = { id ->
                    state.messages.firstOrNull { it.id == id }?.let { forwardTarget = it }
                },
                onShowInChat = { id ->
                    val message = state.messages.firstOrNull { it.id == id }
                    if (message != null) {
                        onDownloadHandled()
                        onCloseVideo()
                        onJumpToMessage(message)
                    }
                },
            )
        }
    }

    if (!active) return

    actionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text("Message") },
            text = {
                Column(
                    // The action list grows with edit history, media and voice
                    // extras; without a scroll the last items (delete) are
                    // clipped on tall-but-bounded dialogs.
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        target.text.take(200).ifBlank { strings.mediaMessage },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val link = MessageLink.forMessage(
                        chatId = target.chatId,
                        messageId = target.id,
                        username = chatUsername,
                        kind = chatKind,
                    )
                    val actions = MessageActions.availability(
                        message = target,
                        link = link,
                        mediaCached = state.mediaFiles.containsKey(target.id),
                    )
                    QuickReactionPicker(
                        target = target,
                        reactions = quickReactions,
                        onEdit = {
                            actionTarget = null
                            quickReactionsEditorOpen = true
                        },
                    ) { emoticon ->
                        onReaction(target, emoticon)
                        actionTarget = null
                    }
                    if (target.id > 0 && target.reactions.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onShowReactions(target)
                                actionTarget = null
                            },
                        ) { Text("Reactions") }
                    }
                    TextButton(
                        onClick = {
                            onReply(target)
                            actionTarget = null
                        },
                    ) { Text(strings.reply) }
                    if (target.id > 0 && !target.outgoing) {
                        TextButton(
                            onClick = {
                                onReadUntil(target)
                                actionTarget = null
                            },
                        ) { Text(strings.readUntil) }
                    }
                    if (target.text.isNotBlank()) {
                        if (actions.copyText) {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(target.text))
                                    actionTarget = null
                                },
                            ) { Text(strings.copyText) }
                        }
                        if (actions.selectText) {
                            TextButton(
                                onClick = {
                                    textSelectTarget = target
                                    actionTarget = null
                                },
                            ) { Text(strings.selectText) }
                        }
                        TextButton(
                            onClick = {
                                onRepeat(target)
                                actionTarget = null
                            },
                        ) { Text(strings.repeat) }
                    }
                    if (actions.copyLink && link != null) {
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(link))
                                actionTarget = null
                            },
                        ) { Text(strings.copyLink) }
                    }
                    if (target.media != null) {
                        val saveLabel = when (target.media?.kind) {
                            MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.VIDEO_NOTE,
                            MediaKind.ANIMATION,
                            -> strings.saveToGallery
                            else -> strings.saveToDownloads
                        }
                        TextButton(
                            // Only cached files can be saved: this action must
                            // not start a hidden download.
                            enabled = actions.saveToGallery,
                            onClick = {
                                onSaveToGallery(target)
                                actionTarget = null
                            },
                        ) { Text(saveLabel) }
                    }
                    run {
                        val shareBody = target.text.ifBlank {
                            if (target.id > 0) messageLink(target.chatId, target.id) else ""
                        }
                        if (shareBody.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    val send = android.content.Intent(
                                        android.content.Intent.ACTION_SEND,
                                    ).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, shareBody)
                                    }
                                    context.startActivity(
                                        android.content.Intent.createChooser(
                                            send,
                                            "Share message",
                                        ),
                                    )
                                    actionTarget = null
                                },
                            ) { Text("Share") }
                        }
                    }
                    if (target.media?.kind == MediaKind.VOICE && target.id > 0) {
                        TextButton(
                            onClick = {
                                onTranscribe(target)
                                actionTarget = null
                            },
                        ) { Text("Transcribe") }
                    }
                    if (target.outgoing && !target.deleted && target.media == null) {
                        TextButton(
                            onClick = {
                                onEdit(target)
                                actionTarget = null
                            },
                        ) { Text(strings.edit) }
                    }
                    if (target.edited) {
                        TextButton(
                            onClick = {
                                onShowEdits(target)
                                actionTarget = null
                            },
                        ) { Text(strings.editHistory) }
                    }
                    TextButton(
                        onClick = {
                            forwardTarget = target
                            actionTarget = null
                        },
                    ) { Text(strings.forward) }
                    if (target.text.isNotBlank() && target.id > 0) {
                        TextButton(
                            onClick = {
                                onTranslate(target)
                                actionTarget = null
                            },
                        ) { Text(strings.translate) }
                    }
                    if (target.id > 0) {
                        val isPinned = state.pinned?.id == target.id
                        TextButton(
                            onClick = {
                                onPinMessage(target, !isPinned)
                                actionTarget = null
                            },
                        ) { Text(if (isPinned) strings.unpin else strings.pin) }
                    }
                    TextButton(
                        onClick = {
                            onStartSelection(target)
                            actionTarget = null
                        },
                    ) { Text("Select") }
                    TextButton(
                        onClick = {
                            detailsTarget = target
                            actionTarget = null
                        },
                    ) { Text(strings.details) }
                    TextButton(
                        onClick = {
                            onDelete(target)
                            actionTarget = null
                        },
                    ) { Text(strings.deleteForEveryone) }
                    TextButton(
                        onClick = {
                            onDeleteLocally(target)
                            actionTarget = null
                        },
                    ) { Text(strings.deleteHere) }
                    if (HistoryDeletionPolicy.canDeleteUntil(target)) {
                        TextButton(
                            onClick = {
                                clearUntilTarget = target
                                actionTarget = null
                            },
                        ) { Text(strings.clearHistory) }
                    }
                    if (target.media != null) {
                        val downloading = target.id in state.downloadingIds
                        TextButton(
                            onClick = {
                                if (downloading) {
                                    onCancelDownload(target)
                                } else {
                                    onDownload(target)
                                }
                                actionTarget = null
                            },
                        ) {
                            Text(if (downloading) strings.cancelDownload else strings.downloadAction)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTarget = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    textSelectTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { textSelectTarget = null },
            title = { Text(strings.selectText) },
            text = {
                // Raw body only: entities are presentation data and would leak
                // markup into the copied text.
                SelectionContainer {
                    Text(
                        text = target.text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(target.text))
                        textSelectTarget = null
                    },
                ) { Text(strings.copyAll) }
            },
            dismissButton = {
                TextButton(onClick = { textSelectTarget = null }) { Text(strings.cancel) }
            },
        )
    }

    reactionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { reactionTarget = null },
            title = { Text(strings.gestureActionReact) },
            text = {
                QuickReactionPicker(
                    target = target,
                    reactions = quickReactions,
                    onEdit = {
                        reactionTarget = null
                        quickReactionsEditorOpen = true
                    },
                ) { emoticon ->
                    onReaction(target, emoticon)
                    reactionTarget = null
                }
            },
            confirmButton = {
                TextButton(onClick = { reactionTarget = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    if (quickReactionsEditorOpen) {
        QuickReactionEditorDialog(
            initial = quickReactions,
            onDismiss = { quickReactionsEditorOpen = false },
            onSave = { updated ->
                onQuickReactionsChange(updated)
                quickReactionsEditorOpen = false
            },
        )
    }

    clearUntilTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { clearUntilTarget = null },
            title = { Text(strings.clearHistory) },
            text = { Text(strings.clearHistoryUntilConfirm) },
            confirmButton = {
                TextButton(
                    onClick = {
                        clearUntilTarget = null
                        onClearHistoryUntil(target)
                    },
                ) { Text(strings.delete) }
            },
            dismissButton = {
                TextButton(onClick = { clearUntilTarget = null }) { Text(strings.cancel) }
            },
        )
    }

    if (state.reactionActors != null || state.reactionActorsLoading ||
        state.reactionActorsError != null
    ) {
        AlertDialog(
            onDismissRequest = onCloseReactions,
            title = { Text("Reactions") },
            text = {
                when {
                    state.reactionActorsLoading -> Box(
                        Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(Modifier.size(24.dp)) }

                    state.reactionActorsError != null -> Text(
                        state.reactionActorsError,
                        color = MaterialTheme.colorScheme.error,
                    )

                    else -> Column(
                        Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        state.reactionActors.orEmpty().forEach { actor ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        actor.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val username = actor.username
                                    if (!username.isNullOrBlank()) {
                                        Text(
                                            "@$username",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    actor.emoticon,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseReactions) { Text(strings.close) }
            },
        )
    }

    if (datePickerOpen) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = JumpToDate.todayPickerMillis(zone),
        )
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(
                    enabled = pickerState.selectedDateMillis != null,
                    onClick = {
                        val millis = pickerState.selectedDateMillis
                        datePickerOpen = false
                        if (millis != null) {
                            jumpToDateInWindow(JumpToDate.epochDayOfPickerMillis(millis))
                        }
                    },
                ) { Text(strings.ok) }
            },
            dismissButton = {
                TextButton(onClick = { datePickerOpen = false }) { Text(strings.cancel) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    state.editHistoryMessageId?.let { _ ->        AlertDialog(
            onDismissRequest = onCloseEdits,
            title = { Text(strings.editHistory) },
            text = {
                val history = state.editHistory
                if (history == null) {
                    Text(strings.loadingEllipsis, style = MaterialTheme.typography.bodySmall)
                } else if (history.isEmpty()) {
                    Text(strings.noEarlierRevisions, style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(history) { edit ->
                            // The revision shows the attachment that was current
                            // before the edit; its text may be empty for a
                            // media-only message.
                            val mediaLabel = edit.mediaKind?.let { kind ->
                                val label = when (kind) {
                                    "photo" -> strings.photos
                                    "video", "video_note", "animation" -> strings.videos
                                    else -> strings.files
                                }
                                "[$label]"
                            }
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                if (mediaLabel != null) {
                                    Text(
                                        text = mediaLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (edit.text.isNotBlank() || mediaLabel == null) {
                                    Text(
                                        text = edit.text.ifBlank { strings.emptyValue },
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                Text(
                                    text = formatMessageTime(edit.editedAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseEdits) { Text(strings.close) }
            },
        )
    }

    if (state.scheduledOpen) {
        AlertDialog(
            onDismissRequest = onCloseScheduled,
            title = { Text(strings.scheduledMessages) },
            text = {
                val error = state.scheduledError
                when {
                    state.scheduledLoading -> Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    error != null -> Column {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onOpenScheduled) { Text(strings.retry) }
                    }
                    state.scheduled.isEmpty() -> Text(
                        text = strings.noScheduledMessages,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(state.scheduled, key = { message -> message.id }) { message ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = message.text.ifBlank { strings.mediaMessage },
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatMessageTime(message.sentAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = { onCancelScheduled(listOf(message.id)) },
                                ) {
                                    Text(strings.cancel)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseScheduled) { Text(strings.close) }
            },
        )
    }

    if (forwardSelection) {
        val anonymous = forwardSelectionAnonymous
        AlertDialog(
            onDismissRequest = {
                forwardSelection = false
                forwardSelectionAnonymous = false
                forwardChoices = emptySet()
            },
            title = { Text(String.format(strings.forwardCountTo, state.selectedIds.size)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(forwardTargets, key = { chat -> chat.id }) { chat ->
                        val checked = chat.id in forwardChoices
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    forwardChoices = if (anonymous) {
                                        // One target per anonymous pass: the
                                        // selection is re-uploaded per chat.
                                        if (checked) emptySet() else setOf(chat.id)
                                    } else if (checked) {
                                        forwardChoices - chat.id
                                    } else {
                                        forwardChoices + chat.id
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (anonymous) {
                                RadioButton(
                                    selected = checked,
                                    onClick = {
                                        forwardChoices = if (checked) emptySet() else setOf(chat.id)
                                    },
                                )
                            } else {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { next ->
                                        forwardChoices = if (next) {
                                            forwardChoices + chat.id
                                        } else {
                                            forwardChoices - chat.id
                                        }
                                    },
                                )
                            }
                            Text(
                                chat.displayTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = forwardChoices.isNotEmpty() && !state.anonymousForwarding,
                    onClick = {
                        val targets = forwardTargets
                            .filter { it.id in forwardChoices }
                            .map { it.id }
                        val selected = state.selectedIds
                        forwardSelection = false
                        forwardSelectionAnonymous = false
                        forwardChoices = emptySet()
                        if (anonymous) {
                            targets.firstOrNull()?.let { onForwardSelectedAnonymously(selected, it) }
                        } else {
                            onForwardSelected(targets)
                        }
                    },
                ) {
                    Text(if (anonymous) strings.forwardWithoutAuthor else strings.forward)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        forwardSelection = false
                        forwardSelectionAnonymous = false
                        forwardChoices = emptySet()
                    },
                ) { Text(strings.cancel) }
            },
        )
    }

    detailsTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { detailsTarget = null },
            title = { Text(strings.messageDetails) },
            text = {
                Column {
                    DetailRow("ID", target.id.toString())
                    DetailRow("Date", formatMessageTime(target.sentAt))
                    DetailRow(strings.directionLabel, if (target.outgoing) "Outgoing" else "Incoming")
                    DetailRow(strings.statusLabel, target.status.name.lowercase())
                    DetailRow(strings.replyToLabel, target.replyTo?.toString() ?: strings.emptyValue)
                    DetailRow(strings.editedLabel, if (target.edited) "yes" else "no")
                    DetailRow(strings.deletedLabel, if (target.deleted) "yes (kept locally)" else "no")
                    target.media?.let { media ->
                        DetailRow(strings.mediaLabel, media.kind.name.lowercase().replace('_', ' '))
                        DetailRow(strings.mimeLabel, media.mimeType.ifBlank { strings.emptyValue })
                        DetailRow(strings.sizeLabel, formatByteSize(media.sizeBytes))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detailsTarget = null }) { Text(strings.close) }
            },
        )
    }

    forwardTarget?.let { target ->
        var anonymous by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { forwardTarget = null },
            title = { Text(strings.forwardTo) },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canForwardAnonymously(target)) {
                                anonymous = !anonymous
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(
                            checked = anonymous,
                            enabled = canForwardAnonymously(target),
                            onCheckedChange = { anonymous = it },
                        )
                        Text(strings.forwardWithoutAuthor, style = MaterialTheme.typography.bodyMedium)
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(forwardTargets, key = { chat -> chat.id }) { chat ->
                            TextButton(
                                onClick = {
                                    if (anonymous) {
                                        onForwardAnonymous(target, chat.id)
                                    } else {
                                        onForward(target, chat.id)
                                    }
                                    forwardTarget = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    chat.displayTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { forwardTarget = null }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FilteredMessageRow(message: Message, onReveal: () -> Unit) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .combinedClickable(onClick = onReveal, onLongClick = onReveal),
        ) {
            Text(
                text = strings.filteredMessageHint,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** Replaces the composer in channels where the account may only read. */
@Composable
private fun ReadOnlyComposerBar(text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface) {
        Column {
            HorizontalDivider(color = colors.outlineVariant)
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun Composer(
    sending: Boolean,
    error: String?,
    draft: String,
    replyingTo: Message?,
    editing: Message? = null,
    botCommands: List<com.ayurust.data.model.BotCommand> = emptyList(),
    replyKeyboard: List<List<com.ayurust.data.model.ReplyButton>>? = null,
    silentSend: Boolean = false,
    markdownCompose: Boolean = false,
    recentEmojis: List<String> = emptyList(),
    onEmojiUsed: (String) -> Unit = {},
    onToggleSilentSend: () -> Unit = {},
    onDraftChange: (String) -> Unit,
    onCancelReply: () -> Unit,
    onCancelEdit: () -> Unit = {},
    onSend: (String) -> Unit,
    onPhotoPicked: (Uri) -> Unit,
    onAlbumPicked: (List<Uri>) -> Unit = {},
    onVideoPicked: (Uri) -> Unit = {},
    onFilePicked: (Uri) -> Unit = {},
    onRecordVideoNote: () -> Unit,
    voice: VoiceRecordingUi? = null,
    onStartVoice: () -> Unit = {},
    onCancelVoice: () -> Unit = {},
    onSendVoice: () -> Unit = {},
    onSchedule: (String, Long) -> Unit = { _, _ -> },
    onScheduleWhenOnline: (String) -> Unit = {},
    onToggleStickers: () -> Unit = {},
    onSendPoll: (String, List<String>, Boolean, Int?) -> Unit = { _, _, _, _ -> },
    onSendLocation: (Double, Double) -> Unit = { _, _ -> },
    onLoadContacts: suspend () -> List<com.ayurust.data.model.Contact> = { emptyList() },
    onSendContact: (com.ayurust.data.model.Contact) -> Unit = {},
) {
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPhotoPicked(uri)
    }
    val albumPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        val selected = uris.take(MAX_ALBUM_PHOTOS)
        when {
            selected.size == 1 -> onPhotoPicked(selected.single())
            selected.size >= 2 -> onAlbumPicked(selected)
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onVideoPicked(uri)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onFilePicked(uri)
    }
    val context = LocalContext.current
    val strings = LocalUiStrings.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) onStartVoice()
    }
    val requestVoice: () -> Unit = {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) onStartVoice() else permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
    }
    var attachMenu by remember { mutableStateOf(false) }
    var pollDialog by remember { mutableStateOf(false) }
    var contactDialog by remember { mutableStateOf(false) }
    var locationDialog by remember { mutableStateOf(false) }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val fix = if (granted.values.any { it }) lastKnownLocation(context) else null
        if (fix != null) onSendLocation(fix.first, fix.second) else locationDialog = true
    }
    var emojiDialog by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { saved ->
        val uri = cameraUri
        cameraUri = null
        if (saved && uri != null) onPhotoPicked(uri)
    }

    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface) {
        Column {
            HorizontalDivider(color = colors.outlineVariant)
            if (!replyKeyboard.isNullOrEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    replyKeyboard.forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { button ->
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        when (button.kind) {
                                            com.ayurust.data.model.ReplyButtonKind.TEXT ->
                                                onSend(button.text)
                                            com.ayurust.data.model.ReplyButtonKind.REQUEST_LOCATION ->
                                                locationDialog = true
                                            com.ayurust.data.model.ReplyButtonKind.REQUEST_POLL ->
                                                pollDialog = true
                                            com.ayurust.data.model.ReplyButtonKind.REQUEST_PHONE,
                                            com.ayurust.data.model.ReplyButtonKind.OTHER -> android.widget.Toast.makeText(
                                                context,
                                                strings.buttonNotSupported,
                                                android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = button.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val commandQuery = draft.takeIf { it.startsWith("/") && !it.contains(' ') }
                ?.removePrefix("/")?.lowercase()
            val commandMatches = if (commandQuery != null) {
                botCommands.filter { it.command.lowercase().startsWith(commandQuery) }.take(4)
            } else {
                emptyList()
            }
            commandMatches.forEach { command ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onDraftChange("/${command.command} ") }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "/${command.command}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = command.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AnimatedComposerBanner("Replying to", replyingTo, "Cancel reply", onCancelReply)
            AnimatedComposerBanner("Editing message", editing, "Cancel edit", onCancelEdit)
            error?.let {
                Text(
                    "Not sent: $it",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (voice != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ComposerIcon(Icons.Filled.Close, "Cancel recording", onCancelVoice)
                    Text(
                        text = formatVoiceTimer(voice.seconds),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Recording",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledIconButton(
                        onClick = onSendVoice,
                        modifier = Modifier.padding(start = 6.dp).size(48.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send voice message",
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            } else {
                    val inputShape = RoundedCornerShape(24.dp)
                    val inputStyle = MaterialTheme.typography.bodyLarge
                    val composerFocus = remember { FocusRequester() }
                    var composerValue by remember { mutableStateOf(TextFieldValue(draft)) }
                    LaunchedEffect(draft) {
                        if (composerValue.text != draft) {
                            composerValue = TextFieldValue(draft, TextRange(draft.length))
                        }
                    }
                    val applyMarkdown: (MarkdownStyle) -> Unit = { style ->
                        val edit = MarkdownWrap.apply(
                            composerValue.text,
                            MarkdownSelection(
                                composerValue.selection.start,
                                composerValue.selection.end,
                            ),
                            style,
                        )
                        composerValue = TextFieldValue(
                            edit.text,
                            TextRange(edit.selection.start, edit.selection.end),
                        )
                        onDraftChange(edit.text)
                        composerFocus.requestFocus()
                    }
                    val clearMarkdown: () -> Unit = {
                        val edit = MarkdownWrap.clear(
                            composerValue.text,
                            MarkdownSelection(
                                composerValue.selection.start,
                                composerValue.selection.end,
                            ),
                        )
                        composerValue = TextFieldValue(
                            edit.text,
                            TextRange(edit.selection.start, edit.selection.end),
                        )
                        onDraftChange(edit.text)
                        composerFocus.requestFocus()
                    }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box {
                        ComposerIcon(Icons.Filled.AttachFile, "Attach", { attachMenu = true })
                        DropdownMenu(
                            expanded = attachMenu,
                            onDismissRequest = { attachMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Photo") },
                                onClick = {
                                    attachMenu = false
                                    photoPicker.launch("image/*")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Camera") },
                                onClick = {
                                    attachMenu = false
                                    val file = java.io.File(
                                        context.cacheDir,
                                        "media/camera-${System.currentTimeMillis()}.jpg",
                                    )
                                    file.parentFile?.mkdirs()
                                    val uri = runCatching {
                                        androidx.core.content.FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.files",
                                            file,
                                        )
                                    }.getOrNull()
                                    if (uri != null) {
                                        cameraUri = uri
                                        takePicture.launch(uri)
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Camera is unavailable",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Video note") },
                                onClick = {
                                    attachMenu = false
                                    onRecordVideoNote()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Album") },
                                onClick = {
                                    attachMenu = false
                                    albumPicker.launch("image/*")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Video") },
                                onClick = {
                                    attachMenu = false
                                    videoPicker.launch("video/*")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("File") },
                                onClick = {
                                    attachMenu = false
                                    filePicker.launch("*/*")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Poll") },
                                onClick = {
                                    attachMenu = false
                                    pollDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Contact") },
                                onClick = {
                                    attachMenu = false
                                    contactDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Location") },
                                onClick = {
                                    attachMenu = false
                                    val coarse = androidx.core.content.ContextCompat.checkSelfPermission(
                                        context,
                                        android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                    val fine = androidx.core.content.ContextCompat.checkSelfPermission(
                                        context,
                                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                    if (!coarse && !fine) {
                                        locationPermission.launch(
                                            arrayOf(
                                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                            ),
                                        )
                                    } else {
                                        val fix = lastKnownLocation(context)
                                        if (fix != null) {
                                            onSendLocation(fix.first, fix.second)
                                        } else {
                                            locationDialog = true
                                        }
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Emoji") },
                                onClick = {
                                    attachMenu = false
                                    emojiDialog = true
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        if (silentSend) {
                                            Icons.Filled.NotificationsOff
                                        } else {
                                            Icons.Filled.Notifications
                                        },
                                        contentDescription = null,
                                    )
                                },
                                text = {
                                    Text(
                                        strings.sendSilently + if (silentSend) " · ✓" else "",
                                    )
                                },
                                onClick = {
                                    attachMenu = false
                                    onToggleSilentSend()
                                },
                            )
                        }
                    }
                    BasicTextField(
                        value = composerValue,
                        onValueChange = { value ->
                            composerValue = value
                            onDraftChange(value.text)
                        },
                        modifier = Modifier.weight(1f).focusRequester(composerFocus),
                        maxLines = 6,
                        enabled = !sending,
                        textStyle = inputStyle.copy(
                            color = if (sending) colors.onSurfaceVariant else colors.onSurface,
                        ),
                        cursorBrush = SolidColor(colors.primary),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .background(colors.surfaceContainer, inputShape)
                                    .border(1.dp, colors.outlineVariant, inputShape)
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (draft.isEmpty()) {
                                    Text(
                                        if (editing != null) "Edit message" else "Message",
                                        style = inputStyle,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    ComposerIcon(
                        icon = Icons.Filled.Face,
                        description = "Stickers",
                        onClick = onToggleStickers,
                    )
                    var scheduleMenu by remember { mutableStateOf(false) }
                    Box {
                        ComposerIcon(
                            icon = Icons.Filled.Schedule,
                            description = "Schedule message",
                            onClick = { scheduleMenu = true },
                        )
                        DropdownMenu(
                            expanded = scheduleMenu,
                            onDismissRequest = { scheduleMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("In 1 hour") },
                                onClick = {
                                    scheduleMenu = false
                                    if (draft.isNotBlank()) onSchedule(draft, 3_600L)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Tomorrow") },
                                onClick = {
                                    scheduleMenu = false
                                    if (draft.isNotBlank()) onSchedule(draft, 86_400L)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("In 1 week") },
                                enabled = false,
                                onClick = { scheduleMenu = false },
                            )
                            DropdownMenuItem(
                                text = { Text("When online") },
                                onClick = {
                                    scheduleMenu = false
                                    if (draft.isNotBlank()) onScheduleWhenOnline(draft)
                                },
                            )
                        }
                    }
                    val submitDraft = {                        val body = composerValue.text.trim()
                        if (body.isNotEmpty()) {
                            if (!sending) {
                                // Clear the field immediately; the state draft is
                                // also cleared by the ViewModel, but a pending
                                // recomposition must not leave stale text behind.
                                composerValue = TextFieldValue("")
                                onSend(body)
                            }
                        } else {
                            requestVoice()
                        }
                    }
                    val action = when {
                        composerValue.text.isBlank() -> ComposerAction.Voice
                        editing != null -> ComposerAction.SaveEdit
                        else -> ComposerAction.Send
                    }
                    ComposerActionButton(action, submitDraft, enabled = !sending)
                }
                if (markdownCompose) {
                    MarkdownToolbar(onStyle = applyMarkdown, onClear = clearMarkdown)
                }
            }
        }
    }
    if (pollDialog) {
        PollComposerDialog(
            onDismiss = { pollDialog = false },
            onSend = { question, options, quiz, correct ->
                pollDialog = false
                onSendPoll(question, options, quiz, correct)
            },
        )
    }
    if (contactDialog) {
        ContactPickerDialog(
            onDismiss = { contactDialog = false },
            loadContacts = onLoadContacts,
            onPick = { contact ->
                contactDialog = false
                onSendContact(contact)
            },
        )
    }
    if (locationDialog) {
        LocationComposerDialog(
            onDismiss = { locationDialog = false },
            onSend = { latitude, longitude ->
                locationDialog = false
                onSendLocation(latitude, longitude)
            },
        )
    }
    if (emojiDialog) {
        EmojiPickerDialog(
            recent = recentEmojis,
            onDismiss = { emojiDialog = false },
            onPick = { emoji ->
                onDraftChange(draft + emoji)
                onEmojiUsed(emoji)
            },
        )
    }
}

/**
 * Last known fix from a foreground provider. Returns `null` when the app has no
 * coarse-location permission or the provider has no cached point yet; callers
 * then fall back to manual coordinates instead of asking for a permission.
 */
// The caller checks ACCESS_COARSE/FINE_LOCATION before asking for the fix;
// lint cannot follow that check through the boolean guard.
@android.annotation.SuppressLint("MissingPermission")
private fun lastKnownLocation(context: android.content.Context): Pair<Double, Double>? {
    val coarse = androidx.core.content.ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val fine = androidx.core.content.ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    if (!coarse && !fine) return null
    val manager = context.getSystemService(android.content.Context.LOCATION_SERVICE)
        as? android.location.LocationManager ?: return null
    return manager.getProviders(true)
        .mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }
        .maxByOrNull { location -> location.time }
        ?.let { location -> location.latitude to location.longitude }
}

/** Composer dialog for a poll or quiz with 2..10 answers. */
@Composable
private fun PollComposerDialog(
    onDismiss: () -> Unit,
    onSend: (String, List<String>, Boolean, Int?) -> Unit,
) {
    val strings = LocalUiStrings.current
    var question by remember { mutableStateOf("") }
    var options by remember { mutableStateOf(listOf("", "")) }
    var quiz by remember { mutableStateOf(false) }
    var correct by remember { mutableStateOf<Int?>(null) }
    val filled = options.count { it.isNotBlank() }
    val correctFilled = !quiz ||
        correct?.let { options.getOrNull(it)?.isNotBlank() == true } == true
    val valid = question.isNotBlank() && filled >= 2 && correctFilled

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New poll") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it.take(300) },
                    label = { Text("Question") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                options.forEachIndexed { index, option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (quiz) {
                            RadioButton(
                                selected = correct == index,
                                onClick = { correct = index },
                            )
                        }
                        OutlinedTextField(
                            value = option,
                            onValueChange = { value ->
                                options = options.toMutableList().also {
                                    it[index] = value.take(300)
                                }
                            },
                            label = { Text("Option ${index + 1}") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                options = options.filterIndexed { i, _ -> i != index }
                                correct = correct?.let { chosen ->
                                    when {
                                        chosen == index -> null
                                        chosen > index -> chosen - 1
                                        else -> chosen
                                    }
                                }
                            },
                            enabled = options.size > 2,
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove option")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                TextButton(
                    onClick = {
                        options = options + ""
                        if (correct == null && quiz) correct = 0
                    },
                    enabled = options.size < 10,
                ) {
                    Text("Add option")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = quiz, onCheckedChange = { checked ->
                        quiz = checked
                        correct = when {
                            checked -> correct ?: 0
                            else -> null
                        }
                    })
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(strings.quiz, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "One correct answer; voters see results after answering.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!quiz) {
                    Text(
                        "Anonymous poll",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleaned = options.map { it.trim() }.filter { it.isNotEmpty() }
                    // Removing blank fields shifts indices; resolve the chosen
                    // answer by its text before handing it to the network layer.
                    val selected = correct?.let { index ->
                        options.getOrNull(index)?.trim()?.let { chosen ->
                            cleaned.indexOfFirst { it == chosen }.takeIf { it >= 0 }
                        }
                    }
                    onSend(question.trim(), cleaned, quiz, if (quiz) selected else null)
                },
                enabled = valid,
            ) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        },
    )
}

/** Manual coordinate entry used when no cached location fix is available. */
@Composable
private fun LocationComposerDialog(
    onDismiss: () -> Unit,
    onSend: (Double, Double) -> Unit,
) {
    val strings = LocalUiStrings.current
    var latitude by remember { mutableStateOf("") }
    var longitude by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send location") },
        text = {
            Column {
                Text(
                    "No recent location fix. Enter coordinates manually.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = latitude,
                    onValueChange = { latitude = it },
                    label = { Text("Latitude") },
                    placeholder = { Text("55.7558") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = longitude,
                    onValueChange = { longitude = it },
                    label = { Text("Longitude") },
                    placeholder = { Text("37.6173") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val lat = latitude.trim().replace(',', '.').toDoubleOrNull()
                    val lon = longitude.trim().replace(',', '.').toDoubleOrNull()
                    if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                        error = "Enter a latitude between -90 and 90 and a longitude between -180 and 180."
                    } else {
                        onSend(lat, lon)
                    }
                },
            ) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        },
    )
}

private enum class ComposerAction(val icon: ImageVector, val description: String) {
    Voice(Icons.Filled.Mic, "Voice message"),
    Send(Icons.AutoMirrored.Filled.Send, "Send"),
    SaveEdit(Icons.Filled.Check, "Save edit"),
}

@Composable
private fun MarkdownToolbar(
    onStyle: (MarkdownStyle) -> Unit,
    onClear: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarkdownToolButton("B", strings.markdownBold, fontWeight = FontWeight.Bold) {
            onStyle(MarkdownStyle.BOLD)
        }
        MarkdownToolButton("I", strings.markdownItalic, fontStyle = FontStyle.Italic) {
            onStyle(MarkdownStyle.ITALIC)
        }
        MarkdownToolButton(
            "S",
            strings.markdownStrike,
            textDecoration = TextDecoration.LineThrough,
        ) {
            onStyle(MarkdownStyle.STRIKE)
        }
        MarkdownToolButton("M", strings.markdownMono, fontFamily = FontFamily.Monospace) {
            onStyle(MarkdownStyle.MONO)
        }
        MarkdownToolButton("</>", strings.markdownCodeBlock, fontFamily = FontFamily.Monospace) {
            onStyle(MarkdownStyle.CODE_BLOCK)
        }
        TextButton(
            onClick = onClear,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.semantics { contentDescription = strings.markdownClear },
        ) {
            Text(
                text = "T×",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MarkdownToolButton(
    label: String,
    description: String,
    fontWeight: FontWeight = FontWeight.Normal,
    fontStyle: FontStyle = FontStyle.Normal,
    textDecoration: TextDecoration? = null,
    fontFamily: FontFamily? = null,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = fontWeight,
            fontStyle = fontStyle,
            textDecoration = textDecoration,
            fontFamily = fontFamily,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ComposerActionButton(action: ComposerAction, onClick: () -> Unit, enabled: Boolean) {
    val motionEnabled = LocalAyuMotionEnabled.current
    val filledColors = IconButtonDefaults.filledIconButtonColors()
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = action.description },
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        AnimatedContent(
            targetState = action,
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
            transitionSpec = {
                val transform = if (motionEnabled) {
                    (fadeIn(AyuMotion.tween(AyuMotion.Standard)) +
                        scaleIn(AyuMotion.tween(AyuMotion.Standard), initialScale = 0.86f)) togetherWith
                        (fadeOut(AyuMotion.tween(AyuMotion.Quick)) +
                            scaleOut(AyuMotion.tween(AyuMotion.Quick), targetScale = 0.86f))
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
                transform.using(null)
            },
            label = "Composer action",
        ) { shown ->
            if (shown == ComposerAction.Voice) {
                Icon(shown.icon, contentDescription = null, modifier = Modifier.size(24.dp))
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        color = if (enabled) filledColors.containerColor else filledColors.disabledContainerColor,
                        shape = CircleShape,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = shown.icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = if (enabled) filledColors.contentColor else filledColors.disabledContentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedComposerBanner(
    title: String,
    target: Message?,
    dismissDescription: String,
    onDismiss: () -> Unit,
) {
    val motionEnabled = LocalAyuMotionEnabled.current
    AnimatedContent(
        targetState = target,
        modifier = Modifier.fillMaxWidth(),
        contentKey = { it != null },
        transitionSpec = {
            val timing = AyuMotion.Standard
            if (motionEnabled) {
                ((slideInVertically(AyuMotion.tween(timing)) { -it / 2 } +
                    fadeIn(AyuMotion.tween(timing))) togetherWith
                    (slideOutVertically(AyuMotion.tween(timing)) { -it / 2 } +
                        fadeOut(AyuMotion.tween(timing)))).using(
                    SizeTransform { _, _ -> AyuMotion.tween(timing) },
                )
            } else {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            }
        },
        label = title,
    ) { shown ->
        if (shown != null) {
            ComposerBanner(title, shown, dismissDescription, onDismiss, dismissEnabled = target != null)
        }
    }
}

@Composable
private fun ComposerIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun ComposerBanner(
    title: String,
    target: Message,
    dismissDescription: String,
    onDismiss: () -> Unit,
    dismissEnabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 5.dp)
            .background(colors.surfaceContainerLow, RoundedCornerShape(14.dp))
            .padding(start = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 3.dp, height = 29.dp)
                .background(colors.primary, RoundedCornerShape(2.dp)),
        )
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                target.text.take(80).ifBlank { "Message" },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ComposerIcon(Icons.Filled.Close, dismissDescription, onDismiss, enabled = dismissEnabled)
    }
}

private fun formatVoiceTimer(seconds: Int): String {
    val minutes = seconds / 60
    return "%d:%02d".format(minutes, seconds % 60)
}

/** Emoji palette used by the composer picker, grouped like Telegram's tabs. */
private val EmojiCategories: List<Pair<String, String>> = listOf(
    "Smileys" to
        "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 " +
        "🤓 😎 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 " +
        "😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴",
    "Animals" to
        "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 " +
        "🦄 🐝 🪱 🐛 🦋 🐌 🐞 🐜 🦟 🦗 🕷 🦂 🐢 🐍 🦎 🦖 🦕 🐙 🦑 🦐 🦞 🦀 🐡 🐠 🐟 🐬",
    "Food" to
        "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🍆 🥑 🥦 🥬 🥒 🌶 🥕 🧄 🧅 " +
        "🥔 🍠 🥐 🥯 🍞 🥖 🥨 🧀 🥚 🍳 🧈 🥞 🧇 🥓 🍔 🍟 🍕 🌭 🥪 🌮 🌯 🥗 🍿 🧂 🍦 🍩 🍪",
    "Activity" to
        "⚽️ 🏀 🏈 ⚾️ 🥎 🎾 🏐 🏉 🥏 🎱 🪀 🏓 🏸 🏒 🏑 🥍 🏏 🪃 🥅 ⛳️ 🪁 🏹 🎣 🤿 🥊 🥋 " +
        "🎽 🛹 🛼 🛷 ⛸ 🥌 🎿 ⛷ 🏂 🪂 🏋️ 🤼 🤸 ⛹️ 🤺 🤾 🏌️ 🏇 🧘 🏄 🏊 🤽 🚣 🧗 🚵 🚴",
    "Travel" to
        "🚗 🚕 🚙 🚌 🚎 🏎 🚓 🚑 🚒 🚐 🚚 🚛 🚜 🦯 🦽 🦼 🛴 🚲 🛵 🏍 🛺 🚨 🚔 🚍 🚘 🚖 " +
        "🚡 🚠 🚟 🚃 🚋 🚞 🚝 🚄 🚅 🚈 🚂 🚆 🚇 🚊 🚉 ✈️ 🛫 🛬 🛩 💺 🛰 🚀 🛸 🚁 🛶 ⛵️",
    "Objects" to
        "⌚️ 📱 📲 💻 ⌨️ 🖥 🖨 🖱 🖲 🕹 🗜 💽 💾 💿 📀 📼 📷 📸 📹 🎥 📽 🎞 📞 ☎️ 📟 📠 " +
        "📺 📻 🎙 🎚 🎛 🧭 ⏱ ⏲ ⏰ 🕰 ⌛️ ⏳ 📡 🔋 🔌 💡 🔦 🕯 🪔 🧯 🛢 💸 💵 💰 💳 💎",
    "Symbols" to
        "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 ☮️ ✝️ ☪️ 🕉 ☸️ ✡️ 🔯 " +
        "🕎 ☯️ ☦️ 🛐 ⛎ ♈️ ♉️ ♊️ ♋️ ♌️ ♍️ ♎️ ♏️ ♐️ ♑️ ♒️ ♓️ 🆔 ⚛️ 🉑 ☢️ ☣️ 📴 📳 🈶 🈚️",
)

/** Compact emoji picker; tapping an emoji appends it to the draft. */
@Composable
private fun EmojiPickerDialog(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    recent: List<String> = emptyList(),
) {
    val strings = LocalUiStrings.current
    var category by remember { mutableIntStateOf(0) }
    val emojis = remember(category) {
        EmojiCategories[category].second.split(' ').filter { it.isNotBlank() }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Emoji") },
        text = {
            Column {
                if (recent.isNotEmpty()) {
                    Text(
                        text = strings.emojiRecent,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        recent.forEach { emoji ->
                            Text(
                                text = emoji,
                                fontSize = 22.sp,
                                modifier = Modifier
                                    .clickable { onPick(emoji) }
                                    .padding(4.dp),
                            )
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    EmojiCategories.forEachIndexed { index, entry ->
                        TextButton(onClick = { category = index }) {
                            Text(
                                text = entry.first,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (index == category) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(8),
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                ) {
                    gridItems(emojis) { emoji ->
                        Text(
                            text = emoji,
                            fontSize = 24.sp,
                            modifier = Modifier
                                .clickable { onPick(emoji) }
                                .padding(6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.close) }
        },
    )
}

@Composable
private fun DaySeparator(label: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = colors.surfaceContainerHighest.copy(alpha = 0.82f),
            contentColor = colors.onSurfaceVariant,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.32f)),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EmptyMessages(error: String?, onRetry: () -> Unit) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No messages cached", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            error ?: "This database has no history for the chat yet. Fetching from Telegram requires the MTProto stage.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) {
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.OutlinedButton(onClick = onRetry) {
                Text(strings.retry)
            }
        }
    }
}

/** Shareable link for a message: t.me/c for channels, tg:// for the rest. */
private fun messageLink(chatId: Long, messageId: Long): String {
    return if (chatId < -1_000_000_000_000L) {
        val internal = -chatId - 1_000_000_000_000L
        "https://t.me/c/$internal/$messageId"
    } else {
        "tg://openmessage?chat_id=$chatId&message_id=$messageId"
    }
}

private fun dayKey(unixSeconds: Long, zone: ZoneId): Int =
    Instant.ofEpochSecond(unixSeconds).atZone(zone).toLocalDate().toEpochDay().toInt()

/**
 * Writes [messages] as an HTML file into `cache/media/exports`, the directory
 * the existing FileProvider already serves. Call from an IO dispatcher; the
 * returned file can be shared with [shareChatExport].
 */
private fun writeChatExport(
    context: android.content.Context,
    title: String,
    messages: List<Message>,
): File {
    val chatId = messages.firstOrNull()?.chatId ?: 0L
    val html = buildChatHtml(title, messages, System.currentTimeMillis())
    val directory = File(File(context.cacheDir, "media"), "exports").apply { mkdirs() }
    val file = File(directory, "$chatId-${System.currentTimeMillis()}.html")
    file.writeText(html, Charsets.UTF_8)
    return file
}

/** Hands an exported HTML file to the system share sheet. */
private fun shareChatExport(context: android.content.Context, file: File, title: String) {
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context,
        "${context.packageName}.files",
        file,
    )
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/html"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(send, title))
}

private fun ChatUiState.isFiltered(message: Message): Boolean =
    message.id !in revealedFiltered &&
        matchesFilterRules(filterRegexes, message.text)

private fun Message.canGroupWith(other: Message): Boolean =
    outgoing == other.outgoing &&
        (outgoing || (senderId != null && senderId == other.senderId)) &&
        (media?.kind != MediaKind.STICKER || text.isNotBlank()) &&
        (other.media?.kind != MediaKind.STICKER || other.text.isNotBlank()) &&
        kotlin.math.abs(sentAt - other.sentAt) <= 300L

/** Telegram rejects albums longer than ten items. */
private const val MAX_ALBUM_PHOTOS = 10

/** How long a "go to date" target stays highlighted. */
private const val JUMP_HIGHLIGHT_MILLIS = 1_500L

/** One conversation row: a standalone message or a run of album photos. */
private sealed interface MessageRow {
    /** Stable list key; the newest member id is unique across rows. */
    val key: Long
    val newest: Message
    val oldest: Message
    val messages: List<Message>
}

private class SingleMessageRow(val message: Message) : MessageRow {
    override val key: Long get() = message.id
    override val newest: Message get() = message
    override val oldest: Message get() = message
    override val messages: List<Message> get() = listOf(message)
}

/** Photos of one album in window order (newest first). */
private class AlbumMessageRow(val photos: List<Message>) : MessageRow {
    override val key: Long get() = photos.first().id
    override val newest: Message get() = photos.first()
    override val oldest: Message get() = photos.last()
    override val messages: List<Message> get() = photos
}

/**
 * Collapses adjacent photos that share a non-null [Message.groupedId] into one
 * album row. The window is newest-first, so the run keeps that order. Filtered
 * messages break a run, and only photos are grouped: mixed albums keep videos
 * and documents as their own rows. Albums that are only partly loaded (a page
 * boundary or a deleted member) therefore render as standalone photos.
 */
private fun buildChatRows(
    messages: List<Message>,
    filtered: (Message) -> Boolean,
): List<MessageRow> {
    val rows = ArrayList<MessageRow>(messages.size)
    var index = 0
    while (index < messages.size) {
        val first = messages[index]
        val groupedId = first.groupedId
        if (groupedId != null && first.isAlbumPhoto() && !filtered(first)) {
            var end = index + 1
            while (
                end < messages.size &&
                messages[end].groupedId == groupedId &&
                messages[end].isAlbumPhoto() &&
                messages[end].outgoing == first.outgoing &&
                !filtered(messages[end])
            ) {
                end += 1
            }
            if (end - index >= 2) {
                rows += AlbumMessageRow(messages.subList(index, end).toList())
                index = end
                continue
            }
        }
        rows += SingleMessageRow(first)
        index += 1
    }
    return rows
}

private fun Message.isAlbumPhoto(): Boolean = media?.kind == MediaKind.PHOTO

/** Entity kinds that already handle taps and must not compete with double-tap reply. */
private val DoubleTapBlockedEntities = setOf(
    EntityKind.TEXT_URL,
    EntityKind.URL,
    EntityKind.EMAIL,
    EntityKind.PHONE,
    EntityKind.MENTION,
    EntityKind.HASHTAG,
    EntityKind.BOT_COMMAND,
)

internal fun canDoubleTapReply(message: Message): Boolean {
    if (message.id <= 0L || message.deleted) return false
    if (message.media != null || message.poll != null) return false
    if (message.markup.isNotEmpty() || !message.replyKeyboard.isNullOrEmpty()) return false
    if (message.text.isBlank()) return false
    if (message.entities.any { it.kind in DoubleTapBlockedEntities }) return false
    val parsed = TelegramText.parse(message.text)
    return parsed.getLinkAnnotations(0, parsed.length).isEmpty()
}

/** Compact reaction picker shared by the message menu and the reaction gesture. */
@Composable
private fun QuickReactionPicker(
    target: Message,
    reactions: List<String>,
    onEdit: () -> Unit,
    onPick: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReactionPalette.sanitize(reactions).forEach { emoticon ->
            val chosen = target.reactions.any { it.chosen && it.emoticon == emoticon }
            TextButton(onClick = { onPick(emoticon) }) {
                Text(
                    text = emoticon,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (chosen) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
        IconButton(onClick = onEdit) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = strings.quickReactionsEdit,
            )
        }
    }
}

/**
 * Edits the ordered quick-reaction palette. Shared by the picker's plus button
 * and Settings so both screens use the same rules and the same grid.
 */
@Composable
fun QuickReactionEditorDialog(
    initial: List<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var draft by remember(initial) { mutableStateOf(ReactionPalette.sanitize(initial)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.quickReactions) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = strings.quickReactionsHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                draft.forEachIndexed { index, emoticon ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = emoticon,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                draft = ReactionPalette.move(draft, index, index - 1)
                            },
                            enabled = index > 0,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowUp,
                                contentDescription = strings.quickReactionsMoveUp,
                            )
                        }
                        IconButton(
                            onClick = {
                                draft = ReactionPalette.move(draft, index, index + 1)
                            },
                            enabled = index < draft.lastIndex,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = strings.quickReactionsMoveDown,
                            )
                        }
                        IconButton(
                            onClick = { draft = ReactionPalette.remove(draft, emoticon) },
                            enabled = draft.size > ReactionPalette.MIN,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = strings.quickReactionsRemove,
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = strings.quickReactionsAdd,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ReactionPalette.COMMON.chunked(COMMON_EMOJI_ROW).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        row.forEach { emoticon ->
                            val selected = emoticon in draft
                            Text(
                                text = emoticon,
                                style = MaterialTheme.typography.titleLarge,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier
                                    .clickable(
                                        enabled = !selected && draft.size < ReactionPalette.MAX,
                                    ) {
                                        draft = ReactionPalette.add(draft, emoticon)
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text(strings.save)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { draft = ReactionPalette.DEFAULT }) {
                    Text(strings.quickReactionsReset)
                }
                TextButton(onClick = onDismiss) {
                    Text(strings.cancel)
                }
            }
        },
    )
}

private const val COMMON_EMOJI_ROW = 6

/**
 * Horizontal message gestures. Both directions are configurable: dragging
 * towards a side whose action is [GestureAction.NONE] is not consumed at all,
 * so the list keeps its normal scrolling and tap behaviour. When a direction is
 * armed, only the horizontal axis is captured past the touch slop.
 */
@Composable
private fun SwipeMessageGesture(
    key: Long,
    rightAction: GestureAction,
    leftAction: GestureAction,
    onAction: (GestureAction) -> Unit,
    content: @Composable () -> Unit,
) {
    val right = when (rightAction) {
        GestureAction.REPLY, GestureAction.PIN -> rightAction
        else -> GestureAction.NONE
    }
    val left = when (leftAction) {
        GestureAction.REPLY, GestureAction.PIN -> leftAction
        else -> GestureAction.NONE
    }
    val density = LocalDensity.current
    val threshold = with(density) { 56.dp.toPx() }
    val maxDrag = with(density) { 88.dp.toPx() }
    var drag by remember(key, right, left) { mutableFloatStateOf(0f) }
    val smoothed by animateFloatAsState(drag, animationSpec = tween(120), label = "message-swipe")
    val progress = (abs(smoothed) / threshold).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth()) {
        if (right != GestureAction.NONE) {
            GestureHintIcon(
                action = right,
                alignment = Alignment.CenterStart,
                alpha = if (smoothed > 0f) progress else 0f,
            )
        }
        if (left != GestureAction.NONE) {
            GestureHintIcon(
                action = left,
                alignment = Alignment.CenterEnd,
                alpha = if (smoothed < 0f) progress else 0f,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(smoothed.roundToInt(), 0) }
                .pointerInput(key, right, left) {
                    if (right == GestureAction.NONE && left == GestureAction.NONE) {
                        return@pointerInput
                    }
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var direction = 0
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (direction == 0) {
                                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                                    val candidate = if (dx > 0) right else left
                                    // No action on this side: leave the gesture to the list.
                                    if (candidate == GestureAction.NONE) break
                                    direction = if (dx > 0) 1 else -1
                                } else if (abs(dy) > touchSlop) {
                                    break
                                }
                            }
                            if (direction != 0) {
                                change.consume()
                                drag = (dx * direction).coerceIn(0f, maxDrag) * direction
                            }
                        }
                        if (direction != 0 && abs(drag) >= threshold) {
                            onAction(if (direction > 0) right else left)
                        }
                        drag = 0f
                    }
                },
        ) {
            content()
        }
    }
}

@Composable
private fun BoxScope.GestureHintIcon(
    action: GestureAction,
    alignment: Alignment,
    alpha: Float,
) {
    Icon(
        imageVector = if (action == GestureAction.PIN) {
            Icons.Filled.PushPin
        } else {
            Icons.AutoMirrored.Filled.Reply
        },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
        modifier = Modifier
            .align(alignment)
            .padding(horizontal = 16.dp)
            .size(20.dp),
    )
}
