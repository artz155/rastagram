package com.ayurust.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramProfileAction
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.CommonChat
import com.ayurust.data.model.Presence
import com.ayurust.data.model.UserProfile
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The shared UiStrings table gains no keys for this screen yet: the labels it
// does not already provide stay local so another screen can extend it
// independently.
private const val SEND_MESSAGE_LABEL = "Send message"
private const val NO_BIO_LABEL = "(no bio)"
private const val PROFILE_LOAD_FAILED_LABEL = "Could not load profile"
private const val MUTE_FAILED_LABEL = "Could not update notifications"

/**
 * Profile of another account: avatar, name, username, phone, bio and premium
 * status, plus the actions that make sense from a private conversation.
 * Groups and channels never reach this screen; they keep [ChatInfoScreen].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfileScreen(
    container: AppContainer,
    chatId: Long,
    onBack: () -> Unit,
    onSendMessage: () -> Unit,
    onOpenChat: (Long, String) -> Unit = { _, _ -> },
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val chatState by container.chatRepository.state.collectAsState()
    val chat = chatState.chats.firstOrNull { it.id == chatId }

    var profile by remember(chatId) { mutableStateOf<UserProfile?>(null) }
    var loading by remember(chatId) { mutableStateOf(true) }
    var error by remember(chatId) { mutableStateOf<String?>(null) }
    var attempt by remember(chatId) { mutableIntStateOf(0) }
    var avatar by remember(chatId) { mutableStateOf<ImageBitmap?>(null) }
    var muteBusy by remember(chatId) { mutableStateOf(false) }
    // The dialog row may be outside the paged chat list (deep link), so the
    // result of the last toggle wins over `chat.muted` until this screen closes.
    var mutedOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    val muted = mutedOverride ?: chat?.muted ?: false
    var blockedOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    var blockBusy by remember(chatId) { mutableStateOf(false) }
    var blockConfirm by remember(chatId) { mutableStateOf(false) }
    var common by remember(chatId) { mutableStateOf<List<CommonChat>>(emptyList()) }
    var commonFailed by remember(chatId) { mutableStateOf(false) }

    LaunchedEffect(chatId, attempt) {
        val result = container.telegramRepository.commonChats(chatId)
        common = result.getOrDefault(emptyList())
        commonFailed = result.isFailure
    }

    LaunchedEffect(chatId, attempt) {
        loading = true
        error = null
        container.telegramRepository.userProfile(chatId)
            .onSuccess { loaded ->
                profile = loaded
                loading = false
            }
            .onFailure { failure ->
                error = failure.message?.takeIf { it.isNotBlank() } ?: PROFILE_LOAD_FAILED_LABEL
                loading = false
            }
    }

    // The Rust session caches the resolved peer while fetching the profile, so
    // the photo can be downloaded immediately afterwards. A failure only keeps
    // the initials avatar, never an error screen.
    LaunchedEffect(profile?.userId) {
        if (profile == null || avatar != null) return@LaunchedEffect
        val file = File(container.appContext.cacheDir, "avatars/$chatId.jpg")
        avatar = withContext(Dispatchers.IO) {
            if (!file.isFile || file.length() == 0L) {
                runCatching {
                    container.telegramRepository.downloadAvatar(chatId, file.absolutePath)
                        .getOrDefault(false)
                }
            }
            if (file.isFile && file.length() > 0L) {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            } else {
                null
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {            TopAppBar(
                title = { Text(strings.profile) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val current = profile
            when {
                current != null -> ProfileContent(
                    profile = current,
                    avatar = avatar,
                    avatarColor = chat?.avatarColor ?: 0,
                    muted = muted,
                    muteBusy = muteBusy,
                    blocked = blockedOverride ?: current.blocked,
                    blockBusy = blockBusy,
                    commonChats = common,
                    commonFailed = commonFailed,
                    strings = strings,
                    onSendMessage = onSendMessage,
                    onOpenChat = onOpenChat,
                    onBlockClick = { blockConfirm = true },
                    onToggleMute = {
                        val target = !muted
                        scope.launch {
                            muteBusy = true
                            container.telegramRepository.setMuted(chatId, target)
                                .onSuccess {
                                    mutedOverride = target
                                    container.chatRepository.refresh()
                                }
                                .onFailure { snackbar.showSnackbar(MUTE_FAILED_LABEL) }
                            muteBusy = false
                        }
                    },
                )
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> ErrorContent(
                    message = error ?: PROFILE_LOAD_FAILED_LABEL,
                    retryLabel = strings.retry,
                    onRetry = { attempt += 1 },
                )
            }
        }
    }

    if (blockConfirm) {
        val blocked = blockedOverride ?: profile?.blocked ?: false
        AlertDialog(
            onDismissRequest = { blockConfirm = false },
            title = { Text(if (blocked) strings.unblockUser else strings.blockConfirmTitle) },
            text = { Text(if (blocked) strings.unblockConfirmText else strings.blockConfirmText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        blockConfirm = false
                        val target = !blocked
                        scope.launch {
                            blockBusy = true
                            container.telegramRepository.setBlocked(chatId, target)
                                .onSuccess {
                                    blockedOverride = target
                                    snackbar.showSnackbar(
                                        if (target) strings.blockUser else strings.unblockUser,
                                    )
                                }
                                .onFailure { snackbar.showSnackbar(strings.actionFailed) }
                            blockBusy = false
                        }
                    },
                ) { Text(if (blocked) strings.unblockUser else strings.blockUser) }
            },
            dismissButton = {
                TextButton(onClick = { blockConfirm = false }) { Text(strings.cancel) }
            },
        )
    }
}

private fun presenceText(
    presence: Presence,
    strings: com.ayurust.ui.strings.UiStrings,
): String? = when (presence) {
    Presence.Online -> strings.online
    is Presence.Offline -> {
        val minutes = ((System.currentTimeMillis() / 1000 - presence.wasOnline) / 60)
            .coerceAtLeast(0)
        when {
            minutes < 1 -> strings.online
            minutes < 60 -> String.format(strings.lastSeenMinutes, minutes)
            minutes < 1_440 -> String.format(strings.lastSeenHours, minutes / 60)
            else -> String.format(strings.lastSeenDays, minutes / 1_440)
        }
    }
    Presence.Recently -> strings.lastSeenRecently
    Presence.LastWeek -> strings.lastSeenWeek
    Presence.LastMonth -> strings.lastSeenMonth
    Presence.Unknown -> null
}

@Composable
private fun ProfileContent(
    profile: UserProfile,
    avatar: ImageBitmap?,
    avatarColor: Int,
    muted: Boolean,
    muteBusy: Boolean,
    blocked: Boolean,
    blockBusy: Boolean,
    commonChats: List<CommonChat>,
    commonFailed: Boolean,
    strings: UiStrings,
    onSendMessage: () -> Unit,
    onOpenChat: (Long, String) -> Unit,
    onBlockClick: () -> Unit,
    onToggleMute: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        val phone = profile.phone?.trim()?.takeIf { it.isNotEmpty() }
        val username = profile.username?.trim()?.trimStart('@')?.takeIf { it.isNotEmpty() }?.let { "@$it" }
        TelegramProfileHeader(
            title = profile.name,
            subtitle = phone,
            username = username,
            badge = {
                if (profile.premium) {
                    Surface(
                        modifier = Modifier.padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = RoundedCornerShape(50),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.premium, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            },
        ) {
            if (avatar != null) {
                Image(
                    bitmap = avatar,
                    contentDescription = null,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            } else {
                InitialsAvatar(title = profile.name, color = avatarColor, size = 96.dp)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                .padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
        ) {
            TelegramProfileAction(
                label = SEND_MESSAGE_LABEL,
                icon = Icons.AutoMirrored.Filled.Send,
                modifier = Modifier.weight(1f),
                onClick = onSendMessage,
            )
            TelegramProfileAction(
                label = if (muted) strings.unmute else strings.mute,
                icon = if (muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                modifier = Modifier.weight(1f),
                enabled = !muteBusy,
                onClick = onToggleMute,
            )
        }
        TelegramSectionGap()
        TelegramSectionHeader(strings.profile)
        presenceText(profile.presence, strings)?.let { presence ->
            TelegramSettingsRow(title = presence, subtitle = strings.lastSeen, icon = Icons.Filled.Schedule)
        }
        if (phone != null) {
            TelegramSettingsRow(title = phone, subtitle = strings.phoneNumber)
        }
        if (username != null) {
            TelegramSettingsRow(title = username, subtitle = strings.username)
        }
        TelegramSettingsRow(title = profile.bio.ifBlank { NO_BIO_LABEL }, subtitle = strings.bio, divider = false)
        TelegramSettingsRow(
            title = if (blocked) strings.unblockUser else strings.blockUser,
            icon = Icons.Filled.Block,
            tone = TelegramTileTone.Red,
            enabled = !blockBusy,
            divider = false,
            onClick = onBlockClick,
        )
        if (commonChats.isNotEmpty() || !commonFailed) {
            TelegramSectionGap()
            TelegramSectionHeader(strings.commonChats)
            if (commonChats.isEmpty()) {
                TelegramSettingsRow(title = strings.commonChatsEmpty, divider = false)
            } else {
                commonChats.forEachIndexed { index, chat ->
                    TelegramSettingsRow(
                        title = chat.title,
                        subtitle = if (chat.kind == ChatKind.CHANNEL) strings.channel else strings.group,
                        icon = if (chat.kind == ChatKind.CHANNEL) Icons.Filled.Campaign else Icons.Filled.Group,
                        divider = index != commonChats.lastIndex,
                        onClick = { onOpenChat(chat.id, chat.title) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorContent(message: String, retryLabel: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(retryLabel) }
    }
}
