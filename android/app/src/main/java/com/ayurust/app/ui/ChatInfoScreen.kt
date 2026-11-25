package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramProfileAction
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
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
        containerColor = MaterialTheme.colorScheme.background,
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
            val kind = when (current?.kind) {
                ChatKind.PRIVATE -> strings.privateChat
                ChatKind.GROUP -> strings.group
                ChatKind.CHANNEL -> strings.channel
                ChatKind.SAVED_MESSAGES -> strings.savedMessages
                ChatKind.SECRET -> strings.secretChat
                null -> null
            }
            TelegramProfileHeader(
                title = current?.displayTitle ?: strings.chat,
                subtitle = kind,
            ) {
                InitialsAvatar(
                    title = current?.title ?: strings.chat,
                    color = current?.avatarColor ?: 0xFF3390EC.toInt(),
                    size = 96.dp,
                )
            }
            if (current != null) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                ) {
                    TelegramProfileAction(
                        icon = Icons.Filled.Search,
                        label = strings.searchInChat,
                        description = strings.searchInChatSubtitle,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenSearch,
                    )
                    TelegramProfileAction(
                        icon = if (current.muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                        label = if (current.muted) strings.unmute else strings.mute,
                        description = strings.muteSubtitle,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                container.telegramRepository.setMuted(current.id, !current.muted)
                                container.chatRepository.refresh()
                                chat = container.chatRepository.state.value.chats
                                    .firstOrNull { it.id == chatId }
                            }
                        },
                    )
                    TelegramProfileAction(
                        icon = Icons.Filled.Delete,
                        label = strings.deleteChat,
                        description = strings.deleteChatSubtitle,
                        modifier = Modifier.weight(1f),
                        destructive = true,
                        onClick = { confirmDelete = true },
                    )
                }
                TelegramSectionGap()
                TelegramSectionHeader(strings.chatInfo)
                TelegramSettingsRow(
                    icon = Icons.Filled.Info,
                    title = current.displayTitle,
                    subtitle = kind,
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.PushPin,
                    title = if (current.pinned) strings.unpin else strings.pin,
                    subtitle = strings.pinSubtitle,
                    divider = false,
                    onClick = {
                        scope.launch {
                            container.chatRepository.setPinned(current.id, !current.pinned)
                            chat = container.chatRepository.state.value.chats
                                .firstOrNull { it.id == chatId }
                        }
                    },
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
