package com.ayurust.feature.chats

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.text.AnnotatedString
import com.ayurust.data.model.Chat
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatMessageTime
import com.ayurust.feature.chats.media.MediaViewer
import com.ayurust.feature.chats.media.MessageBubble
import com.ayurust.ui.components.formatDaySeparator
import kotlinx.coroutines.delay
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
    onStartVoice: () -> Unit = {},
    onCancelVoice: () -> Unit = {},
    onSendVoice: () -> Unit = {},
    forwardTargets: List<Chat> = emptyList(),
    onEdit: (Message) -> Unit = {},
    onSaveEdit: (String) -> Unit = {},
    onCancelEdit: () -> Unit = {},
    onForward: (Message, Long) -> Unit = { _, _ -> },
    onReaction: (Message, String) -> Unit = { _, _ -> },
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
    selectedText: () -> String = { "" },
    onRevealFiltered: (Message) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val zone = remember { ZoneId.systemDefault() }
    var actionTarget by remember { mutableStateOf<Message?>(null) }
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

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(2_000)
                onRefresh()
            }
        }
    }

    LaunchedEffect(listState, state.messages.size, state.remoteExhausted) {
        if (state.remoteExhausted || state.messages.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (lastVisible >= state.messages.lastIndex - 8) onLoadOlder()
            }
    }

    BackHandler(enabled = state.viewer != null || state.videoPlayback != null) {
        if (state.videoPlayback != null) onCloseVideo() else onDownloadHandled()
    }
    BackHandler(enabled = state.selectedIds.isNotEmpty()) {
        onClearSelection()
    }

    Box(modifier.fillMaxSize().imePadding()) {
        Scaffold(
            topBar = {
                if (state.selectedIds.isNotEmpty()) {
                    TopAppBar(
                        title = { Text("${state.selectedIds.size} selected") },
                        navigationIcon = {
                            IconButton(onClick = onClearSelection) {
                                Icon(Icons.Filled.Close, contentDescription = "Cancel selection")
                            }
                        },
                        actions = {
                            IconButton(onClick = { forwardSelection = true }) {
                                Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = "Forward")
                            }
                            IconButton(onClick = {
                                val text = selectedText()
                                if (text.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(text))
                                    onClearSelection()
                                }
                            }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy")
                            }
                            IconButton(onClick = onDeleteSelected) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete")
                            }
                        },
                    )
                } else {
                    TopAppBar(
                        title = {
                            Column {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "Local history · ${state.messages.size} loaded",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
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
                Box(Modifier.weight(1f).fillMaxWidth()) {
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
                                start = 8.dp,
                                end = 8.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                            ),
                        ) {
                            itemsIndexed(
                                items = state.messages,
                                key = { _, message -> message.id },
                                contentType = { _, message ->
                                    if (message.outgoing) "out" else "in"
                                },
                            ) { index, message ->
                                val older = state.messages.getOrNull(index + 1)
                                val showSeparator = older == null ||
                                    dayKey(older.sentAt, zone) != dayKey(message.sentAt, zone)
                                val filtered = message.id !in state.revealedFiltered &&
                                    message.text.isNotBlank() &&
                                    state.filterRegexes.any { it.containsMatchIn(message.text) }
                                Column(Modifier.fillMaxWidth()) {
                                    if (showSeparator) {
                                        DaySeparator(formatDaySeparator(message.sentAt))
                                    }
                                    if (filtered) {
                                        FilteredMessageRow(
                                            message = message,
                                            onReveal = { onRevealFiltered(message) },
                                        )
                                    } else {
                                        MessageBubble(
                                            message = message,
                                            repliedTo = message.replyTo?.let { id ->
                                                state.messages.firstOrNull { it.id == id }
                                            },
                                            thumbnailPath = state.thumbnails[message.id],
                                            onTap = {
                                                if (state.selectedIds.isNotEmpty()) {
                                                    onToggleSelected(message)
                                                } else {
                                                    when (message.media?.kind) {
                                                        MediaKind.STICKER, null -> Unit
                                                        else -> onDownload(message)
                                                    }
                                                }
                                            },
                                            onLongPress = {
                                                if (state.selectedIds.isNotEmpty()) {
                                                    onToggleSelected(message)
                                                } else {
                                                    actionTarget = message
                                                }
                                            },
                                            selected = message.id in state.selectedIds,
                                            onReaction = onReaction,
                                            voicePlayback = state.voicePlayback,
                                            onVoiceToggle = onToggleVoice,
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
                Composer(
                    sending = state.sending,
                    error = state.sendError,
                    draft = state.draft,
                    replyingTo = state.replyingTo,
                    editing = state.editing,
                    onDraftChange = onDraftChange,
                    onCancelReply = onCancelReply,
                    onCancelEdit = onCancelEdit,
                    onSend = { text ->
                        if (state.editing != null) onSaveEdit(text) else onSend(text)
                    },
                    onPhotoPicked = onSendPhoto,
                    onRecordVideoNote = onRecordVideoNote,
                    voice = state.voice,
                    onStartVoice = onStartVoice,
                    onCancelVoice = onCancelVoice,
                    onSendVoice = onSendVoice,
                )
            }
        }

        state.viewer?.let { viewer ->
            MediaViewer(media = viewer, onClose = onDownloadHandled)
        }

        state.videoPlayback?.let { playback ->
            com.ayurust.feature.chats.media.VideoPlaybackDialog(
                playback = playback,
                onClose = onCloseVideo,
            )
        }
    }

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
                        listOf("👍", "❤️", "🔥", "😂", "😢", "🎉").forEach { emoticon ->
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
                        TextButton(
                            onClick = {
                                onRepeat(target)
                                actionTarget = null
                            },
                        ) { Text("Repeat") }
                    }
                    if (target.media?.kind == MediaKind.PHOTO ||
                        target.media?.kind == MediaKind.VIDEO ||
                        target.media?.kind == MediaKind.VIDEO_NOTE ||
                        target.media?.kind == MediaKind.ANIMATION
                    ) {
                        TextButton(
                            onClick = {
                                onSaveToGallery(target)
                                actionTarget = null
                            },
                        ) { Text("Save to gallery") }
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

    state.editHistoryMessageId?.let { _ ->        AlertDialog(
            onDismissRequest = onCloseEdits,
            title = { Text("Edit history") },
            text = {
                val history = state.editHistory
                if (history == null) {
                    Text("Loading…", style = MaterialTheme.typography.bodySmall)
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
                    DetailRow("Reply to", target.replyTo?.toString() ?: "—")
                    DetailRow("Edited", if (target.edited) "yes" else "no")
                    DetailRow("Deleted", if (target.deleted) "yes (kept locally)" else "no")
                    target.media?.let { media ->
                        DetailRow("Media", media.kind.name.lowercase().replace('_', ' '))
                        DetailRow("MIME", media.mimeType.ifBlank { "—" })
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
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .widthIn(max = 280.dp)
                .combinedClickable(onClick = onReveal, onLongClick = onReveal),
        ) {
            Text(
                text = "Filtered message · tap to show",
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
    onDraftChange: (String) -> Unit,
    onCancelReply: () -> Unit,
    onCancelEdit: () -> Unit = {},
    onSend: (String) -> Unit,
    onPhotoPicked: (Uri) -> Unit,
    onRecordVideoNote: () -> Unit,
    voice: VoiceRecordingUi? = null,
    onStartVoice: () -> Unit = {},
    onCancelVoice: () -> Unit = {},
    onSendVoice: () -> Unit = {},
) {
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPhotoPicked(uri)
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

    Surface(tonalElevation = 3.dp) {
        Column {
            replyingTo?.let { target ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Reply: ${target.text.take(80).ifBlank { "message" }}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    TextButton(onClick = onCancelReply) {
                        Text("Cancel")
                    }
                }
            }
            editing?.let { target ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Editing: ${target.text.take(80).ifBlank { "message" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    TextButton(onClick = onCancelEdit) {
                        Text("Cancel")
                    }
                }
            }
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
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancelVoice) {
                        Icon(Icons.Filled.Close, contentDescription = "Cancel recording")
                    }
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
                    IconButton(onClick = onSendVoice) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send voice message",
                        )
                    }
                }
            } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    IconButton(onClick = { attachMenu = true }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "Attach")
                    }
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
                    }
                }
                TextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(if (editing != null) "Edit message" else "Message") },
                    maxLines = 5,
                    enabled = !sending,
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                )
                IconButton(onClick = onRecordVideoNote) {
                    Icon(Icons.Filled.PhotoCamera, contentDescription = "Record video note")
                }
                FilledIconButton(
                    onClick = {
                        val body = draft.trim()
                        if (body.isNotEmpty()) {
                            if (!sending) onSend(body)
                        } else {
                            requestVoice()
                        }
                    },
                    enabled = !sending,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (draft.isBlank()) {
                            Icons.Filled.Mic
                        } else {
                            Icons.AutoMirrored.Filled.Send
                        },
                        contentDescription = if (draft.isBlank()) {
                            "Voice message"
                        } else {
                            "Send"
                        },
                    )
                }
            }
            }
        }
    }
}

private fun formatVoiceTimer(seconds: Int): String {
    val minutes = seconds / 60
    return "%d:%02d".format(minutes, seconds % 60)
}

@Composable
private fun DaySeparator(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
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

private fun dayKey(unixSeconds: Long, zone: ZoneId): Int =
    Instant.ofEpochSecond(unixSeconds).atZone(zone).toLocalDate().toEpochDay().toInt()
