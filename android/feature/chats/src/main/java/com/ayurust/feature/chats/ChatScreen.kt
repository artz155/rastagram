package com.ayurust.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatDaySeparator
import com.ayurust.ui.components.formatMessageTime
import kotlinx.coroutines.flow.distinctUntilChanged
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
) {
    val listState = rememberLazyListState()
    val zone = remember { ZoneId.systemDefault() }
    var actionTarget by remember { mutableStateOf<Message?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(state.downloaded) {
        val downloaded = state.downloaded ?: return@LaunchedEffect
        runCatching {
            val file = java.io.File(downloaded.path)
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

    androidx.compose.runtime.LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                kotlinx.coroutines.delay(2_000)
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

    Scaffold(
        modifier = modifier,
        topBar = {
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
                        androidx.compose.material3.TextButton(onClick = onRetry) {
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
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 8.dp,
                        end = 8.dp,
                        top = 12.dp,
                        bottom = 12.dp,
                    ),
                ) {
                    itemsIndexed(
                        items = state.messages,
                        key = { _, message -> message.id },
                        contentType = { _, message -> if (message.outgoing) "out" else "in" },
                    ) { index, message ->
                        val older = state.messages.getOrNull(index + 1)
                        val showSeparator = older == null ||
                            dayKey(older.sentAt, zone) != dayKey(message.sentAt, zone)
                        Column(Modifier.fillMaxWidth()) {
                            if (showSeparator) {
                                DaySeparator(formatDaySeparator(message.sentAt))
                            }
                            MessageBubble(
                                message = message,
                                repliedTo = message.replyTo?.let { id ->
                                    state.messages.firstOrNull { it.id == id }
                                },
                                onReply = { actionTarget = message },
                            )
                        }
                    }
                    if (state.loadingOlder) {
                        item(key = "older-loader", contentType = "loader") {
                            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp)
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
                onDraftChange = onDraftChange,
                onCancelReply = onCancelReply,
                onSend = onSend,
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
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onReply(target)
                            actionTarget = null
                        },
                    ) { Text("Reply") }
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onDelete(target)
                            actionTarget = null
                        },
                    ) { Text("Delete") }
                    if (target.media != null) {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                onDownload(target)
                                actionTarget = null
                            },
                        ) { Text("Download") }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { actionTarget = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun Composer(
    sending: Boolean,
    error: String?,
    draft: String,
    replyingTo: Message?,
    onDraftChange: (String) -> Unit,
    onCancelReply: () -> Unit,
    onSend: (String) -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column {
            replyingTo?.let { target ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Reply: ${target.text.take(80).ifBlank { "message" }}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    androidx.compose.material3.TextButton(onClick = onCancelReply) {
                        Text("Cancel")
                    }
                }
            }
            error?.let {
                Text(
                    "Not sent: $it",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Message") },
                    maxLines = 5,
                    enabled = !sending,
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                androidx.compose.material3.Button(
                    onClick = {
                        val body = draft.trim()
                        if (body.isNotEmpty()) {
                            onSend(body)
                        }
                    },
                    enabled = !sending && draft.isNotBlank(),
                ) {
                    Text(if (sending) "Sending" else "Send")
                }
            }
        }
    }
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: Message,
    repliedTo: Message?,
    onReply: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (message.outgoing) 16.dp else 4.dp,
                bottomEnd = if (message.outgoing) 4.dp else 16.dp,
            ),
            color = if (message.outgoing) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier
                .widthIn(max = 320.dp)
                .combinedClickable(onClick = {}, onLongClick = onReply),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (message.replyTo != null) {
                    Text(
                        text = "Reply: " + (
                            repliedTo?.text?.take(80)?.ifBlank { null }
                                ?: "message #${message.replyTo}"
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                val media = message.media
                if (media != null) {
                    Text(
                        text = "${media.kind.name.lowercase().replaceFirstChar { it.uppercase() }} · " +
                            formatByteSize(media.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                if (message.text.isNotEmpty()) {
                    Text(message.text, style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatMessageTime(message.sentAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (message.outgoing) {
                        Spacer(Modifier.widthIn(min = 4.dp))
                        Text(
                            text = statusGlyph(message.status),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.status == MessageStatus.READ) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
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

private fun statusGlyph(status: MessageStatus): String = when (status) {
    MessageStatus.SENDING -> "\u2026"
    MessageStatus.SENT -> "\u2713"
    MessageStatus.READ -> "\u2713\u2713"
    MessageStatus.FAILED -> "!"
}

private fun dayKey(unixSeconds: Long, zone: ZoneId): Int =
    Instant.ofEpochSecond(unixSeconds).atZone(zone).toLocalDate().toEpochDay().toInt()
