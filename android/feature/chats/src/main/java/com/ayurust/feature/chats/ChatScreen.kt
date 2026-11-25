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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ayurust.data.model.Chat
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.Message
import com.ayurust.feature.chats.media.MediaViewer
import com.ayurust.feature.chats.media.AlbumBubble
import com.ayurust.feature.chats.media.MessageBubble
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.components.conversationWallpaper
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatDaySeparator
import com.ayurust.ui.components.formatMessageTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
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
    onReaction: (Message, String) -> Unit = { _, _ -> },
    onShowReactions: (Message) -> Unit = {},
    onCloseReactions: () -> Unit = {},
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
    onForwardSelected: (Long) -> Unit = {},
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
    showSenders: Boolean = false,
    onToggleStickers: () -> Unit = {},
    onSendSticker: (com.ayurust.data.model.Sticker) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onSearchQuery: (String) -> Unit = {},
    onSearchFilter: (String) -> Unit = {},
    onJumpToMessage: (Message) -> Unit = {},
    onPinMessage: (Message, Boolean) -> Unit = { _, _ -> },
    onOpenInfo: () -> Unit = {},
    onVideoPicked: (android.net.Uri) -> Unit = {},
    onFilePicked: (android.net.Uri) -> Unit = {},
    onVotePoll: (Message, Int) -> Unit = { _, _ -> },
    onInlineButton: (Message, InlineButton) -> Unit = { _, _ -> },
    onSendPoll: (String, List<String>, Boolean, Int?) -> Unit = { _, _, _, _ -> },
    onSendLocation: (Double, Double) -> Unit = { _, _ -> },
    active: Boolean = true,
    wallpaper: com.ayurust.ui.components.WallpaperStyle =
        com.ayurust.ui.components.WallpaperStyle.PATTERN,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showJumpButton by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 3 }
    }
    val rows = remember(state.messages, state.filterRegexes, state.revealedFiltered) {
        buildChatRows(state.messages) { state.isFiltered(it) }
    }
    LaunchedEffect(state.jumpRequest) {
        val id = state.highlightedId ?: return@LaunchedEffect
        val index = rows.indexOfFirst { row -> row.messages.any { it.id == id } }
        if (index >= 0) {
            listState.animateScrollToItem(index)
        }
    }
    val motionEnabled = LocalAyuMotionEnabled.current
    val scrolled by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    var actionTarget by remember { mutableStateOf<Message?>(null) }
    var datePickerOpen by remember { mutableStateOf(false) }
    var forwardTarget by remember { mutableStateOf<Message?>(null) }
    var forwardSelection by remember { mutableStateOf(false) }
    var detailsTarget by remember { mutableStateOf<Message?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(state.notice) {
        state.notice?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    fun handleInlineButton(message: Message, button: InlineButton) {
        when (val kind = button.kind) {
            is com.ayurust.data.model.InlineButtonKind.Callback -> onInlineButton(message, button)
            is com.ayurust.data.model.InlineButtonKind.Url ->
                runCatching { uriHandler.openUri(kind.url) }
            is com.ayurust.data.model.InlineButtonKind.WebView ->
                runCatching { uriHandler.openUri(kind.url) }
            is com.ayurust.data.model.InlineButtonKind.Copy ->
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(kind.text))
            is com.ayurust.data.model.InlineButtonKind.SwitchInline ->
                onDraftChange(kind.query)
            com.ayurust.data.model.InlineButtonKind.Other -> Unit
        }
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
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(2_000)
                onRefresh()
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
        if (state.videoPlayback != null) onCloseVideo() else onDownloadHandled()
    }
    BackHandler(enabled = active && state.selectedIds.isNotEmpty()) {
        onClearSelection()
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
                                    if (selecting) "${state.selectedIds.size} selected" else title,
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
                                        typingLabel ?: "Local history · ${state.messages.size} loaded",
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
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                }
                            }
                        },
                        actions = {
                            if (selecting) {
                                IconButton(onClick = onSelectAll) {
                                    Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
                                }
                                IconButton(onClick = { forwardSelection = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "Forward")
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
                                    Icon(Icons.Filled.Search, contentDescription = "Search in chat")
                                }
                                var menuOpen by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) {
                                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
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
                                            text = { Text("Scheduled messages") },
                                            onClick = {
                                                menuOpen = false
                                                onOpenScheduled()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Go to date") },
                                            onClick = {
                                                menuOpen = false
                                                datePickerOpen = true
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
                        color = colors.outlineVariant.copy(alpha = if (scrolled) 1f else 0f),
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
                                Text("Retry")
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
                                text = "Pinned",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.padding(horizontal = 4.dp))
                            Text(
                                text = pinnedMessage.text.ifBlank { "Media message" },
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
                            "text" to "All",
                            "photo" to "Photos",
                            "video" to "Videos",
                            "file" to "Files",
                            "link" to "Links",
                            "voice" to "Voice",
                            "music" to "Music",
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
                                        text = hit.text.ifBlank { "Media message" },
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
                Box(Modifier.weight(1f).fillMaxWidth().conversationWallpaper(wallpaper)) {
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
                                                SwipeToReply(
                                                    key = message.id,
                                                    enabled = state.selectedIds.isEmpty() &&
                                                        state.editing == null,
                                                    onReply = { onReply(message) },
                                                ) {
                                                    MessageBubble(
                                                        message = message,
                                                        repliedTo = message.replyTo?.let { id ->
                                                            state.messages.firstOrNull { it.id == id }
                                                        },
                                                        thumbnailPath = state.thumbnails[message.id],
                                                        onTap = { openMedia(message) },
                                                        onLongPress = { longPress(message) },
                                                        selected = message.id in state.selectedIds,
                                                        onReaction = onReaction,
                                                        onVote = onVotePoll,
                                                        onInlineButton = { button -> handleInlineButton(message, button) },
                                                        voicePlayback = state.voicePlayback,
                                                        onVoiceToggle = onToggleVoice,
                                                        onVoiceSpeed = onVoiceSpeed,
                                                        joinsPrevious = previous != null &&
                                                            !state.isFiltered(previous) &&
                                                            message.canGroupWith(previous),
                                                        joinsNext = newer != null &&
                                                            dayKey(newer.sentAt, zone) == day &&
                                                            !state.isFiltered(newer) &&
                                                            message.canGroupWith(newer),
                                                        translatedText = state.translations[message.id],
                                                        transcription = state.transcriptions[message.id],
                                                        senderName = if (showSenders && !message.outgoing) {
                                                            state.senderNames[message.senderId]
                                                        } else {
                                                            null
                                                        },
                                                        highlighted = state.highlightedId == message.id,
                                                    )
                                                }
                                            }
                                        }
                                        is AlbumMessageRow -> AlbumBubble(
                                            messages = row.photos,
                                            repliedTo = row.photos.firstNotNullOfOrNull { photo ->
                                                photo.replyTo
                                            }?.let { id -> state.messages.firstOrNull { it.id == id } },
                                            thumbnails = state.thumbnails,
                                            onTap = openMedia,
                                            onLongPress = longPress,
                                            onReaction = onReaction,
                                            selected = row.messages.any { it.id in state.selectedIds },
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
                                            highlighted = row.messages.any {
                                                it.id == state.highlightedId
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
                    )
                }
                Composer(
                    sending = state.sending,
                    error = state.sendError,
                    draft = state.draft,
                    replyingTo = state.replyingTo,
                    editing = state.editing,
                    botCommands = state.botCommands,
                    replyKeyboard = remember(state.messages) {
                        state.messages
                            .sortedByDescending { it.id }
                            .firstOrNull { it.replyKeyboard != null }
                            ?.replyKeyboard
                    },
                    silentSend = state.silentSend,
                    onToggleSilentSend = onToggleSilentSend,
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
                )
            }
        }

        if (showJumpButton) {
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

        state.viewer?.takeIf { active }?.let { viewer ->
            MediaViewer(media = viewer, onClose = onDownloadHandled)
        }

        state.videoPlayback?.takeIf { active }?.let { playback ->
            com.ayurust.feature.chats.media.VideoPlaybackDialog(
                playback = playback,
                onClose = onCloseVideo,
            )
        }
    }

    if (!active) return

    actionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text("Message") },
            text = {
                Column {
                    Text(
                        target.text.take(200).ifBlank { "Media message" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 6.dp),
                    ) {
                        listOf("рџ‘Ќ", "вќ¤пёЏ", "рџ”Ґ", "рџ‚", "рџў", "рџЋ‰").forEach { emoticon ->
                            val chosen = target.reactions.any {
                                it.chosen && it.emoticon == emoticon
                            }
                            TextButton(
                                onClick = {
                                    onReaction(target, emoticon)
                                    actionTarget = null
                                },
                            ) {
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
                    ) { Text("Reply") }
                    if (target.text.isNotBlank()) {
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(target.text))
                                actionTarget = null
                            },
                        ) { Text("Copy") }
                        if (target.id > 0) {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(messageLink(target.chatId, target.id)))
                                    actionTarget = null
                                },
                            ) { Text("Copy link") }
                        }
                        TextButton(
                            onClick = {
                                onRepeat(target)
                                actionTarget = null
                            },
                        ) { Text("Repeat") }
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
                    if (target.media != null) {
                        val saveLabel = when (target.media?.kind) {
                            MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.VIDEO_NOTE,
                            MediaKind.ANIMATION,
                            -> "Save to gallery"
                            else -> "Save to downloads"
                        }
                        TextButton(
                            onClick = {
                                onSaveToGallery(target)
                                actionTarget = null
                            },
                        ) { Text(saveLabel) }
                    }
                    if (target.outgoing && !target.deleted && target.media == null) {
                        TextButton(
                            onClick = {
                                onEdit(target)
                                actionTarget = null
                            },
                        ) { Text("Edit") }
                    }
                    if (target.edited) {
                        TextButton(
                            onClick = {
                                onShowEdits(target)
                                actionTarget = null
                            },
                        ) { Text("Edit history") }
                    }
                    TextButton(
                        onClick = {
                            forwardTarget = target
                            actionTarget = null
                        },
                    ) { Text("Forward") }
                    if (target.text.isNotBlank() && target.id > 0) {
                        TextButton(
                            onClick = {
                                onTranslate(target)
                                actionTarget = null
                            },
                        ) { Text("Translate") }
                    }
                    if (target.id > 0) {
                        val isPinned = state.pinned?.id == target.id
                        TextButton(
                            onClick = {
                                onPinMessage(target, !isPinned)
                                actionTarget = null
                            },
                        ) { Text(if (isPinned) "Unpin" else "Pin") }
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
                    ) { Text("Details") }
                    TextButton(
                        onClick = {
                            onDelete(target)
                            actionTarget = null
                        },
                    ) { Text("Delete for everyone") }
                    TextButton(
                        onClick = {
                            onDeleteLocally(target)
                            actionTarget = null
                        },
                    ) { Text("Delete here") }
                    if (target.media != null) {
                        TextButton(
                            onClick = {
                                onDownload(target)
                                actionTarget = null
                            },
                        ) { Text("Download") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTarget = null }) {
                    Text("Cancel")
                }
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
                TextButton(onClick = onCloseReactions) { Text("Close") }
            },
        )
    }

    if (datePickerOpen) {
        val pickerState = androidx.compose.material3.rememberDatePickerState()
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(
                    enabled = pickerState.selectedDateMillis != null,
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            onJumpToDate(millis / 1000L)
                        }
                        datePickerOpen = false
                    },
                ) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { datePickerOpen = false }) { Text("Cancel") }
            },
        ) {
            androidx.compose.material3.DatePicker(state = pickerState)
        }
    }

    state.editHistoryMessageId?.let { _ ->        AlertDialog(
            onDismissRequest = onCloseEdits,
            title = { Text("Edit history") },
            text = {
                val history = state.editHistory
                if (history == null) {
                    Text("LoadingвЂ¦", style = MaterialTheme.typography.bodySmall)
                } else if (history.isEmpty()) {
                    Text("No earlier revisions stored.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(history) { edit ->
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(
                                    text = edit.text.ifBlank { "(empty)" },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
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
                TextButton(onClick = onCloseEdits) { Text("Close") }
            },
        )
    }

    if (state.scheduledOpen) {
        AlertDialog(
            onDismissRequest = onCloseScheduled,
            title = { Text("Scheduled messages") },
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
                        TextButton(onClick = onOpenScheduled) { Text("Retry") }
                    }
                    state.scheduled.isEmpty() -> Text(
                        text = "No scheduled messages",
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
                                        text = message.text.ifBlank { "Media message" },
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
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseScheduled) { Text("Close") }
            },
        )
    }

    if (forwardSelection) {
        AlertDialog(
            onDismissRequest = { forwardSelection = false },
            title = { Text("Forward ${state.selectedIds.size} to") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(forwardTargets, key = { chat -> chat.id }) { chat ->
                        TextButton(
                            onClick = {
                                onForwardSelected(chat.id)
                                forwardSelection = false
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
            },
            confirmButton = {
                TextButton(onClick = { forwardSelection = false }) { Text("Cancel") }
            },
        )
    }

    detailsTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { detailsTarget = null },
            title = { Text("Message details") },
            text = {
                Column {
                    DetailRow("ID", target.id.toString())
                    DetailRow("Date", formatMessageTime(target.sentAt))
                    DetailRow("Direction", if (target.outgoing) "Outgoing" else "Incoming")
                    DetailRow("Status", target.status.name.lowercase())
                    DetailRow("Reply to", target.replyTo?.toString() ?: "вЂ”")
                    DetailRow("Edited", if (target.edited) "yes" else "no")
                    DetailRow("Deleted", if (target.deleted) "yes (kept locally)" else "no")
                    target.media?.let { media ->
                        DetailRow("Media", media.kind.name.lowercase().replace('_', ' '))
                        DetailRow("MIME", media.mimeType.ifBlank { "вЂ”" })
                        DetailRow("Size", formatByteSize(media.sizeBytes))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detailsTarget = null }) { Text("Close") }
            },
        )
    }

    forwardTarget?.let { target ->        AlertDialog(
            onDismissRequest = { forwardTarget = null },
            title = { Text("Forward to") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(forwardTargets, key = { chat -> chat.id }) { chat ->
                        TextButton(
                            onClick = {
                                onForward(target, chat.id)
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
            },
            confirmButton = {
                TextButton(onClick = { forwardTarget = null }) { Text("Cancel") }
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
                text = "Filtered message В· tap to show",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
    var locationDialog by remember { mutableStateOf(false) }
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
    val hasDraft = draft.isNotBlank()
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
                                        if (button.kind ==
                                            com.ayurust.data.model.ReplyButtonKind.TEXT
                                        ) {
                                            onSend(button.text)
                                        } else {
                                            android.widget.Toast.makeText(
                                                context,
                                                button.text,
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    ComposerIcon(
                        icon = if (silentSend) {
                            Icons.Filled.NotificationsOff
                        } else {
                            Icons.Filled.Notifications
                        },
                        description = "Send without sound",
                        onClick = onToggleSilentSend,
                    )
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
                                text = { Text("Location") },
                                onClick = {
                                    attachMenu = false
                                    val fix = lastKnownLocation(context)
                                    if (fix != null) {
                                        onSendLocation(fix.first, fix.second)
                                    } else {
                                        locationDialog = true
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
                        }
                    }
                    val inputShape = RoundedCornerShape(24.dp)
                    val inputStyle = MaterialTheme.typography.bodyLarge
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier.weight(1f),
                        maxLines = 5,
                        enabled = !sending,
                        textStyle = inputStyle.copy(
                            color = if (sending) colors.onSurfaceVariant else colors.onSurface,
                        ),
                        cursorBrush = SolidColor(colors.primary),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .background(colors.surfaceContainer, inputShape)
                                    .border(1.dp, colors.outlineVariant, inputShape)
                                    .padding(horizontal = 15.dp, vertical = 11.dp),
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
                    ComposerIcon(Icons.Filled.PhotoCamera, "Record video note", onRecordVideoNote)
                    val submitDraft = {
                        val body = draft.trim()
                        if (body.isNotEmpty()) {
                            if (!sending) onSend(body)
                        } else {
                            requestVoice()
                        }
                    }
                    val action = when {
                        !hasDraft -> ComposerAction.Voice
                        editing != null -> ComposerAction.SaveEdit
                        else -> ComposerAction.Send
                    }
                    ComposerActionButton(action, submitDraft, enabled = !sending)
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
            onDismiss = { emojiDialog = false },
            onPick = { emoji -> onDraftChange(draft + emoji) },
        )
    }
}

/**
 * Last known fix from a foreground provider. Returns `null` when the app has no
 * coarse-location permission or the provider has no cached point yet; callers
 * then fall back to manual coordinates instead of asking for a permission.
 */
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
                        Text("Quiz", style = MaterialTheme.typography.bodyMedium)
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
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Manual coordinate entry used when no cached location fix is available. */
@Composable
private fun LocationComposerDialog(
    onDismiss: () -> Unit,
    onSend: (Double, Double) -> Unit,
) {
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
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private enum class ComposerAction(val icon: ImageVector, val description: String) {
    Voice(Icons.Filled.Mic, "Voice message"),
    Send(Icons.AutoMirrored.Filled.Send, "Send"),
    SaveEdit(Icons.Filled.Check, "Save edit"),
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
) {
    var category by remember { mutableIntStateOf(0) }
    val emojis = remember(category) {
        EmojiCategories[category].second.split(' ').filter { it.isNotBlank() }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Emoji") },
        text = {
            Column {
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
            TextButton(onClick = onDismiss) { Text("Close") }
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
                Text("Retry")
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

private fun ChatUiState.isFiltered(message: Message): Boolean =
    message.id !in revealedFiltered &&
        message.text.isNotBlank() &&
        filterRegexes.any { it.containsMatchIn(message.text) }

private fun Message.canGroupWith(other: Message): Boolean =
    outgoing == other.outgoing &&
        (outgoing || (senderId != null && senderId == other.senderId)) &&
        (media?.kind != MediaKind.STICKER || text.isNotBlank()) &&
        (other.media?.kind != MediaKind.STICKER || other.text.isNotBlank()) &&
        kotlin.math.abs(sentAt - other.sentAt) <= 300L

/** Telegram rejects albums longer than ten items. */
private const val MAX_ALBUM_PHOTOS = 10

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

/**
 * Telegram's swipe-to-reply: dragging a message to the right reveals the reply
 * arrow and arms the reply when released past a short threshold. Only the
 * horizontal axis is consumed, so the list still scrolls vertically and taps
 * pass through to the bubble.
 */
@Composable
private fun SwipeToReply(
    key: Long,
    enabled: Boolean,
    onReply: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val threshold = with(density) { 56.dp.toPx() }
    val maxDrag = with(density) { 88.dp.toPx() }
    var drag by remember(key, enabled) { mutableFloatStateOf(0f) }
    val smoothed by animateFloatAsState(drag, animationSpec = tween(120), label = "reply-swipe")
    Box(Modifier.fillMaxWidth()) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.Reply,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(
                alpha = (smoothed / threshold).coerceIn(0f, 1f),
            ),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 16.dp)
                .size(20.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(smoothed.roundToInt(), 0) }
                .pointerInput(key, enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { drag = 0f },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            drag = (drag + amount).coerceIn(0f, maxDrag)
                        },
                        onDragEnd = {
                            if (drag >= threshold) onReply()
                            drag = 0f
                        },
                        onDragCancel = { drag = 0f },
                    )
                },
        ) {
            content()
        }
    }
}
