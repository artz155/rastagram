package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramProfileAction
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Participant
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch

/**
 * Basic chat info: the local dialog row, its kind and the actions that do not
 * need extra network data (mute, pin, clear history, delete).
 */
private fun ttlLabel(seconds: Long, strings: com.ayurust.ui.strings.UiStrings): String = when {
    seconds <= 0L -> strings.autoDeleteOff
    seconds < 86_400L -> "${seconds / 3_600} h"
    seconds < 604_800L -> strings.autoDeleteDay
    seconds < 2_592_000L -> strings.autoDeleteWeek
    else -> strings.autoDeleteMonth
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoScreen(
    container: AppContainer,
    chatId: Long,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenUser: (Long) -> Unit = {},
) {
    var chat by remember(chatId) { mutableStateOf<Chat?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var leaveBusy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var inviteName by remember { mutableStateOf("") }
    var inviteBusy by remember { mutableStateOf(false) }
    var members by remember(chatId) { mutableStateOf<List<Participant>>(emptyList()) }
    var membersLoading by remember(chatId) { mutableStateOf(false) }
    var membersFailed by remember(chatId) { mutableStateOf(false) }
    var membersReload by remember(chatId) { mutableIntStateOf(0) }
    var ttlSeconds by remember(chatId) { mutableStateOf(0L) }
    var showTtl by remember(chatId) { mutableStateOf(false) }
    var ttlBusy by remember(chatId) { mutableStateOf(false) }
    var confirmClear by remember(chatId) { mutableStateOf(false) }
    var clearBusy by remember(chatId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    LaunchedEffect(chatId) {
        chat = container.chatRepository.state.value.chats.firstOrNull { it.id == chatId }
    }

    val membersVisible = chat?.kind == ChatKind.GROUP || chat?.kind == ChatKind.CHANNEL
    LaunchedEffect(chatId) {
        ttlSeconds = container.telegramRepository.chatTtl(chatId).getOrDefault(0L)
    }
    LaunchedEffect(chatId, membersVisible, membersReload) {
        if (!membersVisible) return@LaunchedEffect
        membersLoading = true
        membersFailed = false
        container.telegramRepository.participants(chatId)
            .onSuccess { members = it }
            .onFailure { membersFailed = true }
        membersLoading = false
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
                if (membersVisible) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.members,
                        trailing = {
                            if (members.isNotEmpty()) {
                                Text(
                                    "${members.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                    TelegramSettingsRow(
                        icon = Icons.Filled.PersonAdd,
                        title = strings.addMember,
                        subtitle = strings.inviteUsernameHint,
                        onClick = {
                            actionError = false
                            inviteName = ""
                            showInvite = true
                        },
                    )
                    when {
                        membersLoading -> Box(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }

                        membersFailed -> TelegramSettingsRow(
                            title = strings.membersUnavailable,
                            subtitle = strings.retry,
                            tone = TelegramTileTone.Red,
                            divider = false,
                            onClick = { membersReload += 1 },
                        )

                        members.isEmpty() -> TelegramSettingsRow(
                            title = strings.membersEmpty,
                            divider = false,
                        )

                        else -> members.forEachIndexed { index, member ->
                            MemberRow(
                                name = member.name,
                                username = member.username,
                                divider = index != members.lastIndex,
                                admin = member.admin,
                                onClick = { onOpenUser(member.userId) },
                            )
                        }
                    }
                    TelegramSettingsRow(
                        icon = Icons.AutoMirrored.Filled.Logout,
                        title = strings.leaveChat,
                        tone = TelegramTileTone.Red,
                        divider = false,
                        enabled = !leaveBusy,
                        onClick = {
                            actionError = false
                            confirmLeave = true
                        },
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
                    divider = true,
                    onClick = {
                        scope.launch {
                            container.chatRepository.setPinned(current.id, !current.pinned)
                            chat = container.chatRepository.state.value.chats
                                .firstOrNull { it.id == chatId }
                        }
                    },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.DeleteSweep,
                    title = strings.clearHistory,
                    subtitle = strings.clearHistoryHint,
                    tone = TelegramTileTone.Red,
                    divider = false,
                    enabled = !clearBusy,
                    onClick = { confirmClear = true },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.Timer,
                    title = strings.autoDelete,
                    subtitle = ttlLabel(ttlSeconds, strings),
                    divider = false,
                    enabled = !ttlBusy,
                    onClick = { showTtl = true },
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { if (!clearBusy) confirmClear = false },
            title = { Text(strings.clearHistory) },
            text = { Text(strings.clearHistoryText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            clearBusy = true
                            container.telegramRepository.clearHistory(chatId)
                                .onSuccess {
                                    container.chatRepository.refresh()
                                    confirmClear = false
                                    onBack()
                                }
                                .onFailure { actionError = true }
                            clearBusy = false
                        }
                    },
                ) { Text(strings.clear) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showTtl) {
        val options = listOf(
            0L to strings.autoDeleteOff,
            86_400L to strings.autoDeleteDay,
            604_800L to strings.autoDeleteWeek,
            2_592_000L to strings.autoDeleteMonth,
        )
        AlertDialog(
            onDismissRequest = { if (!ttlBusy) showTtl = false },
            title = { Text(strings.autoDelete) },
            text = {
                Column {
                    options.forEach { (seconds, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !ttlBusy) {
                                    scope.launch {
                                        ttlBusy = true
                                        container.telegramRepository.setChatTtl(chatId, seconds)
                                            .onSuccess {
                                                ttlSeconds = seconds
                                                showTtl = false
                                            }
                                        ttlBusy = false
                                    }
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = ttlSeconds == seconds,
                                onClick = null,
                                enabled = !ttlBusy,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTtl = false }) { Text(strings.cancel) }
            },
        )
    }

    if (confirmDelete) {        AlertDialog(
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

    if (showInvite) {
        AlertDialog(
            onDismissRequest = { if (!inviteBusy) showInvite = false },
            title = { Text(strings.addMember) },
            text = {
                Column {
                    OutlinedTextField(
                        value = inviteName,
                        onValueChange = {
                            inviteName = it
                            actionError = false
                        },
                        singleLine = true,
                        enabled = !inviteBusy,
                        label = { Text(strings.username) },
                        placeholder = { Text(strings.inviteUsernameHint) },
                    )
                    if (actionError) {
                        Text(
                            strings.actionFailed,
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !inviteBusy && inviteName.isNotBlank(),
                    onClick = {
                        val username = inviteName.trim()
                            .removePrefix("https://t.me/")
                            .removePrefix("http://t.me/")
                            .removePrefix("t.me/")
                            .removePrefix("@")
                        if (username.isBlank()) {
                            actionError = true
                            return@TextButton
                        }
                        inviteBusy = true
                        scope.launch {
                            container.telegramRepository.inviteToGroup(chatId, username)
                                .onSuccess { participant ->
                                    showInvite = false
                                    actionError = false
                                    members = (members + participant).distinctBy { it.userId }
                                }
                                .onFailure { actionError = true }
                            inviteBusy = false
                        }
                    },
                ) { Text(strings.add) }
            },
            dismissButton = {
                TextButton(enabled = !inviteBusy, onClick = { showInvite = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { if (!leaveBusy) confirmLeave = false },
            title = { Text(strings.leaveChatQuestion) },
            text = {
                Text(if (actionError) strings.actionFailed else strings.leaveChatText)
            },
            confirmButton = {
                TextButton(
                    enabled = !leaveBusy,
                    onClick = {
                        leaveBusy = true
                        scope.launch {
                            container.telegramRepository.leaveChat(chatId)
                                .onSuccess {
                                    leaveBusy = false
                                    confirmLeave = false
                                    container.chatRepository.refresh()
                                    onBack()
                                }
                                .onFailure {
                                    leaveBusy = false
                                    actionError = true
                                }
                        }
                    },
                ) { Text(strings.leaveChat) }
            },
            dismissButton = {
                TextButton(enabled = !leaveBusy, onClick = { confirmLeave = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun MemberRow(
    name: String,
    username: String?,
    divider: Boolean,
    admin: Boolean = false,
    onClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialsAvatar(title = name, color = 0xFF3390EC.toInt(), size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (admin) "$name · admin" else name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!username.isNullOrBlank()) {
                    Text(
                        "@$username",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (divider) {
            HorizontalDivider(modifier = Modifier.padding(start = 70.dp), thickness = 0.5.dp)
        }
    }
}
