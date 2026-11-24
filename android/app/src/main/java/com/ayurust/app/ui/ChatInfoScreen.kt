package com.ayurust.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.ui.components.InitialsAvatar
import kotlinx.coroutines.launch

/**
 * Basic chat info: the local dialog row, its kind and the actions that do not
 * need extra network data (mute, pin, clear history, delete).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoScreen(
    container: AppContainer,
    chatId: Long,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    var chat by remember(chatId) { mutableStateOf<Chat?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    LaunchedEffect(chatId) {
        chat = container.chatRepository.state.value.chats.firstOrNull { it.id == chatId }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.chatInfo) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            val current = chat
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InitialsAvatar(
                    title = current?.title ?: strings.chat,
                    color = current?.avatarColor ?: 0xFF3390EC.toInt(),
                    size = 72.dp,
                )
                Spacer(Modifier.padding(horizontal = 8.dp))
                Column {
                    Text(
                        text = current?.displayTitle ?: strings.chat,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when (current?.kind) {
                            ChatKind.PRIVATE -> strings.privateChat
                            ChatKind.GROUP -> strings.group
                            ChatKind.CHANNEL -> strings.channel
                            ChatKind.SAVED_MESSAGES -> strings.savedMessages
                            ChatKind.SECRET -> strings.secretChat
                            null -> ""
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (current != null) {
                InfoRow(
                    icon = Icons.Filled.Search,
                    title = strings.searchInChat,
                    subtitle = strings.searchInChatSubtitle,
                    onClick = onOpenSearch,
                )
                InfoRow(
                    icon = Icons.Filled.NotificationsOff,
                    title = if (current.muted) strings.unmute else strings.mute,
                    subtitle = strings.muteSubtitle,
                    onClick = {
                        scope.launch {
                            container.telegramRepository.setMuted(current.id, !current.muted)
                            container.chatRepository.refresh()
                            chat = container.chatRepository.state.value.chats
                                .firstOrNull { it.id == chatId }
                        }
                    },
                )
                InfoRow(
                    icon = Icons.Filled.PushPin,
                    title = if (current.pinned) strings.unpin else strings.pin,
                    subtitle = strings.pinSubtitle,
                    onClick = {
                        scope.launch {
                            container.chatRepository.setPinned(current.id, !current.pinned)
                            chat = container.chatRepository.state.value.chats
                                .firstOrNull { it.id == chatId }
                        }
                    },
                )
                InfoRow(
                    icon = Icons.Filled.Delete,
                    title = strings.deleteChat,
                    subtitle = strings.deleteChatSubtitle,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { confirmDelete = true },
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(strings.deleteChatQuestion) },
            text = { Text(strings.deleteChatText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            container.chatRepository.delete(chatId)
                            confirmDelete = false
                            onBack()
                        }
                    },
                ) { Text(strings.delete) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun InfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (tint == MaterialTheme.colorScheme.onSurface) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                tint
            },
        )
        Spacer(Modifier.padding(horizontal = 10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = tint)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
